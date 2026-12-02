package app.marginalia.net

import net.dankito.readability4j.extended.Readability4JExtended
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.safety.Safelist
import java.io.ByteArrayInputStream
import java.io.IOException

data class Extracted(
    val title: String?,
    val author: String?,
    val siteName: String?,
    val html: String,
    val text: String,
    val imageUrl: String?,
    val published: Long?,
    val excerpt: String?,
    /** The page marks itself as subscriber-only, so the text may stop early. */
    val paywalled: Boolean = false,
)

/** Signs that a page is behind a paywall. */
object Paywall {
    private val notFree = Regex(""""isAccessibleForFree"\s*:\s*"?(false|no)"?""", RegexOption.IGNORE_CASE)
    private const val WALL_SELECTOR =
        "[class~=(?i)paywall], [id~=(?i)paywall], [data-testid~=(?i)paywall], " +
            ".tp-modal, .piano-offer, [class~=(?i)subscriber-only], [class~=(?i)premium-content-gate]"

    fun detect(doc: Document, articleText: String): Boolean {
        val ld = doc.select("script[type=application/ld+json]").any { notFree.containsMatchIn(it.data()) }
        val locked = doc.select("meta[property=article:content_tier], meta[name=article:content_tier]")
            .any { it.attr("content").equals("locked", true) || it.attr("content").equals("metered", true) }
        val wall = doc.select(WALL_SELECTOR).isNotEmpty() && articleText.length < 2500
        return ld || locked || wall
    }

    /** archive.ph's list of saved copies of a page. */
    fun archiveSearchUrl(url: String) = "https://archive.ph/$url"
}

/** Pulls the readable article out of a web page (Mozilla Readability port). */
object Extractor {
    fun extract(url: String): Extracted {
        val page = try {
            Net.get(url, Net.ACCEPT_HTML)
        } catch (e: IOException) {
            val m = Regex("HTTP (\\d+)").find(e.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            if (m == 401 || m == 402 || m == 403) {
                throw IOException("The site refused the download (HTTP $m). It may be behind a paywall or block apps.", e)
            }
            throw e
        }
        return fromHtml(page.finalUrl, page.bytes, page.charsetName)
    }

    fun fromHtml(url: String, bytes: ByteArray, charset: String?): Extracted {
        val doc = Jsoup.parse(ByteArrayInputStream(bytes), charset, url)
        return fromDocument(url, doc)
    }

    fun fromDocument(url: String, doc: Document): Extracted {
        fun meta(vararg selectors: String): String? = selectors.firstNotNullOfOrNull { sel ->
            doc.selectFirst(sel)?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
        }

        val siteName = meta("meta[property=og:site_name]", "meta[name=application-name]")
        val image = meta("meta[property=og:image]", "meta[name=twitter:image]")?.let { Urls.resolve(url, it) }
        val published = Dates.parse(
            meta("meta[property=article:published_time]", "meta[name=date]", "meta[itemprop=datePublished]")
                ?: doc.selectFirst("time[datetime]")?.attr("datetime")
        )
        val metaAuthor = meta("meta[name=author]")
        val metaTitle = meta("meta[property=og:title]")

        val parsed = try {
            Readability4JExtended(url, doc.outerHtml()).parse()
        } catch (e: Exception) {
            throw IOException("Couldn't read the article on this page.", e)
        }
        val raw = parsed.content ?: throw IOException(noText(doc))
        val clean = HtmlClean.clean(raw, url)
        val text = Jsoup.parse(clean).text()
        if (text.length < 80) throw IOException(noText(doc))

        return Extracted(
            title = parsed.title?.trim()?.takeIf { it.isNotEmpty() } ?: metaTitle ?: doc.title().trim().takeIf { it.isNotEmpty() },
            author = parsed.byline?.trim()?.takeIf { it.isNotEmpty() && it.length < 120 } ?: metaAuthor,
            siteName = siteName ?: Urls.host(url),
            html = clean,
            text = text,
            imageUrl = image ?: Images.firstIn(clean, url),
            published = published,
            excerpt = (parsed.excerpt?.trim()?.takeIf { it.isNotEmpty() } ?: text).take(300),
            paywalled = Paywall.detect(doc, text),
        )
    }

    private fun noText(doc: Document): String =
        if (Paywall.detect(doc, "")) "Couldn't find the article text. The page looks subscriber-only (paywall)."
        else "Couldn't find the article text on this page."
}

/** Picks a preview picture out of article HTML when the page names none. */
object Images {
    /** The first real picture in [html]: skips data: URIs and tiny images such as tracking pixels and icons. */
    fun firstIn(html: String?, baseUri: String): String? {
        if (html.isNullOrBlank()) return null
        return Jsoup.parseBodyFragment(html, baseUri).select("img[src]").firstNotNullOfOrNull { img ->
            val small = listOf("width", "height").any { (img.attr(it).toIntOrNull() ?: Int.MAX_VALUE) < 80 }
            img.absUrl("src").takeIf { !small && (it.startsWith("https://") || it.startsWith("http://")) }
        }
    }
}

/** Strips scripts, styles, iframes and event handlers; keeps readable markup and images. */
object HtmlClean {
    private val safelist: Safelist = Safelist.relaxed()
        .addTags("figure", "figcaption", "hr", "mark", "abbr", "time", "del", "ins", "s", "sup", "sub")
        .addAttributes("img", "srcset", "alt", "title")
        .addProtocols("img", "src", "http", "https", "data")

    fun clean(html: String, baseUri: String): String {
        val doc = Jsoup.parseBodyFragment(html, baseUri)
        // Lazy-loaded images keep the real address in a data attribute.
        doc.select("img").forEach { img ->
            val src = img.attr("src")
            if (src.isBlank() || src.startsWith("data:")) {
                listOf("data-src", "data-lazy-src", "data-original", "data-url")
                    .firstNotNullOfOrNull { img.attr(it).takeIf { v -> v.isNotBlank() } }
                    ?.let { img.attr("src", it) }
            }
        }
        return Jsoup.clean(doc.body().html(), baseUri, safelist)
    }
}

/** Finds the feed for a site address, or accepts a feed address directly. */
object Discovery {
    private val guesses = listOf("/feed", "/rss", "/feed.xml", "/rss.xml", "/atom.xml", "/index.xml", "/feed/")

    fun find(url: String): Pair<String, ParsedFeed> {
        val page = Net.get(url, Net.ACCEPT_FEED)
        tryParse(page)?.let { return page.finalUrl to it }

        val doc = Jsoup.parse(ByteArrayInputStream(page.bytes), page.charsetName, page.finalUrl)
        val advertised = doc.select("link[rel~=(?i)alternate][type~=(?i)(rss|atom)]")
            .map { it.absUrl("href") }
            .filter { it.isNotBlank() }
        val candidates = advertised + guesses.map { Urls.resolve(page.finalUrl, it) }
        for (candidate in candidates.distinct()) {
            val p = runCatching { Net.get(candidate, Net.ACCEPT_FEED) }.getOrNull() ?: continue
            tryParse(p)?.let { return p.finalUrl to it }
        }
        throw IOException("No RSS or Atom feed found at that address.")
    }

    private fun tryParse(page: Net.Page): ParsedFeed? {
        if (!FeedParser.looksLikeFeed(page.bytes)) return null
        return runCatching { FeedParser.parse(page.bytes, page.finalUrl) }.getOrNull()
    }
}
