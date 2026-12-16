package app.marginalia.data

import androidx.room.withTransaction
import app.marginalia.files.FileText
import app.marginalia.files.PickedFile
import app.marginalia.net.Discovery
import app.marginalia.net.Extracted
import app.marginalia.net.Extractor
import app.marginalia.net.FeedParser
import app.marginalia.net.HtmlClean
import app.marginalia.net.Inbox
import app.marginalia.net.Net
import app.marginalia.net.ParsedFeed
import app.marginalia.net.Urls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException

class Repository(private val db: AppDatabase, private val inboxAddress: () -> String?) {
    private val feedDao = db.feeds()
    private val articleDao = db.articles()
    private val highlightDao = db.highlights()

    companion object {
        /** Unsaved feed items older than this are dropped. */
        private const val KEEP_MS = 60L * 24 * 60 * 60 * 1000
        /** Feed bodies with at least this much text are treated as the full article. */
        private const val FULL_TEXT_CHARS = 1500
    }

    private fun now() = System.currentTimeMillis()

    /** Counts words for articles saved before reading times existed. Cheap once done: finds nothing. */
    suspend fun backfillWordCounts() = withContext(Dispatchers.IO) {
        articleDao.uncounted().forEach { articleDao.setWordCount(it.id, countWords(it.textContent)) }
    }

    // ---- reading ----

    val feeds: Flow<List<Feed>> = feedDao.observeAll()
    fun feedItems(feedId: Long?, unreadOnly: Boolean) = articleDao.observeFeedItems(feedId, unreadOnly)
    fun byState(state: Int, starredOnly: Boolean = false) = articleDao.observeByState(state, starredOnly)
    fun article(id: Long) = articleDao.observe(id)
    fun highlights(articleId: Long) = highlightDao.observeFor(articleId)
    suspend fun get(id: Long) = articleDao.get(id)
    suspend fun highlightList(articleId: Long) = highlightDao.forArticle(articleId)
    suspend fun archivedNotExported() = articleDao.archivedNotExported()

    suspend fun search(query: String, includeFeedItems: Boolean): List<ArticleSummary> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return articleDao.search("%$q%", includeFeedItems)
    }

    // ---- feeds ----

    suspend fun feedsStale(): Boolean {
        val all = feedDao.all()
        return all.isNotEmpty() && all.any { now() - it.lastFetched > 30 * 60 * 1000 }
    }

    suspend fun addFeed(input: String): Feed = withContext(Dispatchers.IO) {
        val (feedUrl, parsed) = Discovery.find(Urls.normalize(input))
        feedDao.byUrl(feedUrl)?.let { return@withContext it }
        val title = parsed.title?.takeIf { it.isNotBlank() } ?: Urls.host(feedUrl)
        val id = feedDao.insert(Feed(url = feedUrl, title = title, siteUrl = parsed.siteUrl, lastFetched = now()))
        val feed = feedDao.get(id) ?: feedDao.byUrl(feedUrl) ?: error("Couldn't save the feed.")
        storeItems(feed, parsed, initial = true)
        feed
    }

    /** Returns one message per feed that failed. */
    suspend fun refreshAll(): List<String> = withContext(Dispatchers.IO) {
        val limit = Semaphore(4)
        val errors = coroutineScope {
            feedDao.all().map { feed -> async { limit.withPermit { refreshFeed(feed) } } }.awaitAll()
        }.filterNotNull()
        articleDao.prune(now() - KEEP_MS)
        errors
    }

    private suspend fun refreshFeed(feed: Feed): String? = try {
        val page = Net.get(feed.url, Net.ACCEPT_FEED)
        val parsed = FeedParser.parse(page.bytes, feed.url)
        storeItems(feed, parsed, initial = false)
        feedDao.update(feed.copy(lastFetched = now(), lastError = null))
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val msg = e.message ?: e.javaClass.simpleName
        feedDao.update(feed.copy(lastFetched = now(), lastError = msg))
        "${feed.title}: $msg"
    }

    private suspend fun storeItems(feed: Feed, parsed: ParsedFeed, initial: Boolean): Int {
        val cutoff = now() - KEEP_MS
        var added = 0
        parsed.items.forEachIndexed { index, item ->
            val link = item.link ?: item.guid?.takeIf { it.startsWith("http") } ?: return@forEachIndexed
            // Skip old items, except a first batch when a feed is new (so quiet blogs aren't empty).
            val published = item.published
            if (!(initial && index < 10) && published != null && published < cutoff) return@forEachIndexed
            val url = Urls.resolve(feed.url, link)
            val body = item.contentHtml ?: item.summaryHtml
            val clean = body?.let { HtmlClean.clean(it, url) }
            val text = clean?.let { Jsoup.parse(it).text() }.orEmpty()
            val isFull = text.length >= FULL_TEXT_CHARS
            val title = item.title?.let { Jsoup.parse(it).text() }?.takeIf { it.isNotBlank() } ?: url
            val article = Article(
                url = url,
                feedId = feed.id,
                title = title,
                author = item.author,
                siteName = feed.title,
                summary = text.take(300).takeIf { it.isNotBlank() },
                contentHtml = if (isFull) clean else null,
                textContent = if (isFull) text else null,
                wordCount = if (isFull) countWords(text) else 0,
                imageUrl = item.imageUrl,
                publishedAt = published,
            )
            if (articleDao.insert(article) != -1L) added++
        }
        return added
    }

    suspend fun deleteFeed(id: Long) = db.withTransaction {
        articleDao.deleteUnsavedFromFeed(id)
        articleDao.detachFromFeed(id)
        feedDao.delete(id)
    }

    suspend fun markAllRead(feedId: Long?) = articleDao.markAllRead(feedId)

    /** Returns (added, total). */
    suspend fun importOpml(text: String): Pair<Int, Int> {
        val urls = FeedParser.opmlFeedUrls(text)
        var ok = 0
        for (u in urls) {
            try {
                addFeed(u); ok++
            } catch (e: CancellationException) {
                throw e
            } catch (ignored: Exception) {
            }
        }
        return ok to urls.size
    }

    // ---- articles ----

    /** Saves a link to the Library and downloads its text. Returns the article id. */
    suspend fun saveUrl(raw: String): Long = withContext(Dispatchers.IO) {
        val url = Urls.normalize(raw)
        val existing = articleDao.byUrl(url)
        val id = if (existing != null) {
            if (existing.state == STATE_FEED) articleDao.setState(existing.id, STATE_SAVED, now())
            existing.id
        } else {
            val newId = articleDao.insert(Article(url = url, title = url, siteName = Urls.host(url), state = STATE_SAVED))
            if (newId == -1L) articleDao.byUrl(url)!!.id else newId
        }
        try {
            ensureContent(id)
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: Exception) {
            // The error is stored on the article; the reader offers a retry.
        }
        id
    }

    private val inboxLock = Mutex()

    /**
     * Saves the links waiting in the desktop inbox to the Library, then removes them from the inbox.
     * Returns how many were saved, or null when no inbox is set up. Throws if the inbox can't be reached.
     */
    suspend fun checkInbox(): Int? {
        val address = inboxAddress() ?: return null
        return inboxLock.withLock {
            withContext(Dispatchers.IO) {
                val items = Inbox.parse(Net.get(Inbox.listUrl(address), "text/plain").text())
                var saved = 0
                val done = mutableListOf<String>()
                for (item in items) {
                    try {
                        saveUrl(item.url)
                        saved++
                        done += item.id
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IllegalArgumentException) {
                        done += item.id // not a web address: drop it
                    } catch (ignored: Exception) {
                        // left in the inbox for next time
                    }
                }
                done.chunked(50).forEach { Inbox.parse(Net.get(Inbox.ackUrl(address, it), "text/plain").text()) }
                saved
            }
        }
    }

    private fun Net.Page.text() = String(bytes, Charsets.UTF_8)

    /**
     * Archives an article you read but don't want in Obsidian: it stays in the Archive as a record, and
     * "Export unexported archive" skips it. Works on feed items too; their text is downloaded so the record is complete.
     */
    suspend fun archiveWithoutExport(id: Long) {
        articleDao.archiveWithoutExport(id, now())
        try {
            ensureContent(id)
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: Exception) {
        }
    }

    suspend fun saveFromFeed(id: Long) {
        articleDao.setState(id, STATE_SAVED, now())
        try {
            ensureContent(id)
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: Exception) {
        }
    }

    /** Downloads the article text if we don't have it and haven't already failed. */
    suspend fun ensureContent(id: Long) {
        val a = articleDao.get(id) ?: return
        if (a.contentHtml == null && a.extractError == null) extractInto(id)
    }

    /** (Re)downloads the article text from the web. */
    suspend fun extractInto(id: Long) = withContext(Dispatchers.IO) {
        val a = articleDao.get(id) ?: return@withContext
        if (isLocalUrl(a.url)) return@withContext
        try {
            val r = Extractor.extract(a.url)
            articleDao.setContent(id, r.title, r.author, r.siteName, r.html, r.text, r.imageUrl, r.published, r.excerpt, r.paywalled, countWords(r.text))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            articleDao.setError(id, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    /**
     * Replaces an article's text with the text from another address (an archive.ph copy, say).
     * The article keeps its own link, highlights and notes.
     */
    suspend fun loadFromLink(id: Long, link: String) = withContext(Dispatchers.IO) {
        val a = articleDao.get(id) ?: return@withContext
        val url = Urls.normalize(link)
        val r = try {
            Extractor.extract(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val host = Urls.host(url)
            if (host.startsWith("archive.")) {
                throw IOException(
                    "${e.message} archive.ph often blocks apps. Open the copy in your browser, save it as a PDF " +
                        "(Share > Print > Save as PDF), then use \"Load text from a file\".",
                    e,
                )
            }
            throw e
        }
        keepIdentity(a, r).let {
            articleDao.setContent(id, it.title, it.author, it.siteName, it.html, it.text, it.imageUrl, it.published, it.excerpt, it.paywalled, countWords(it.text))
        }
    }

    /** Replaces an article's text with the text of a file (a PDF of the page, say). */
    suspend fun loadFromFile(id: Long, file: PickedFile) = withContext(Dispatchers.IO) {
        val a = articleDao.get(id) ?: return@withContext
        val r = keepIdentity(a, FileText.read(file)).copy(paywalled = false)
        articleDao.setContent(id, r.title, r.author, r.siteName, r.html, r.text, r.imageUrl, r.published, r.excerpt, false, countWords(r.text))
    }

    /** Keeps the article's own title and site when it already has them. */
    private fun keepIdentity(a: Article, r: Extracted): Extracted = r.copy(
        title = if (a.title == a.url) r.title else null,
        author = if (a.author == null) r.author else null,
        siteName = null,
        imageUrl = null,
    )

    /** Saves a file (PDF, Word, EPUB, HTML, Markdown, text) to the Library. Returns the article id. */
    suspend fun importFile(file: PickedFile): Long = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-1").digest(file.bytes).joinToString("") { "%02x".format(it) }.take(12)
        val url = LOCAL_PREFIX + digest + "/" + file.name
        articleDao.byUrl(url)?.let { existing ->
            if (existing.state != STATE_SAVED) articleDao.setState(existing.id, STATE_SAVED, now())
            return@withContext existing.id
        }
        val r = FileText.read(file)
        val id = articleDao.insert(
            Article(
                url = url,
                title = r.title ?: file.name,
                author = r.author,
                siteName = r.siteName,
                summary = r.excerpt,
                contentHtml = r.html,
                textContent = r.text,
                wordCount = countWords(r.text),
                publishedAt = r.published,
                state = STATE_SAVED,
                isRead = false,
            )
        )
        if (id == -1L) articleDao.byUrl(url)!!.id else id
    }

    suspend fun setPaywalled(id: Long, paywalled: Boolean) = articleDao.setPaywalled(id, paywalled)

    suspend fun setState(id: Long, state: Int) = articleDao.setState(id, state, now())
    suspend fun markRead(id: Long, read: Boolean) = articleDao.setRead(id, read)

    /** Stars or unstars an article. Starring a feed item also saves it, so it shows in the Library. */
    suspend fun setStarred(id: Long, starred: Boolean) {
        articleDao.setStarred(id, starred)
        if (starred && articleDao.get(id)?.state == STATE_FEED) saveFromFeed(id)
    }
    suspend fun setNote(id: Long, note: String) = articleDao.setNote(id, note)
    suspend fun setTags(id: Long, tags: String) = articleDao.setTags(id, tags)
    suspend fun setProgress(id: Long, progress: Float) = articleDao.setProgress(id, progress)
    suspend fun markExported(id: Long) = articleDao.setExported(id, now())

    suspend fun delete(id: Long) = db.withTransaction {
        highlightDao.deleteFor(id)
        articleDao.delete(id)
    }

    // ---- highlights ----

    suspend fun addHighlight(h: Highlight): Long = highlightDao.insert(h)
    suspend fun updateHighlight(h: Highlight) = highlightDao.update(h)
    suspend fun deleteHighlight(id: Long) = highlightDao.delete(id)
}
