package app.marginalia.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Article lifecycle: a feed item, saved to the Library, or archived. */
const val STATE_FEED = 0
const val STATE_SAVED = 1
const val STATE_ARCHIVED = 2

@Entity(tableName = "feeds", indices = [Index(value = ["url"], unique = true)])
data class Feed(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val siteUrl: String? = null,
    val lastFetched: Long = 0,
    val lastError: String? = null,
)

@Entity(
    tableName = "articles",
    indices = [Index(value = ["url"], unique = true), Index("feedId"), Index("state")],
)
data class Article(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val feedId: Long? = null,
    val title: String,
    val author: String? = null,
    val siteName: String? = null,
    /** Plain-text teaser shown in lists. */
    val summary: String? = null,
    /** Cleaned article HTML shown in the reader; null until fetched. */
    val contentHtml: String? = null,
    /** Plain text of the article, used for search. */
    val textContent: String? = null,
    val imageUrl: String? = null,
    val publishedAt: Long? = null,
    val addedAt: Long = System.currentTimeMillis(),
    /** When the article last moved between feed / library / archive. */
    val stateAt: Long = System.currentTimeMillis(),
    val state: Int = STATE_FEED,
    val isRead: Boolean = false,
    val note: String = "",
    /** Comma separated. */
    val tags: String = "",
    val exportedAt: Long? = null,
    val scrollProgress: Float = 0f,
    val extractError: String? = null,
    /** The page looked subscriber-only when it was downloaded; the reader suggests archive.ph. */
    @ColumnInfo(defaultValue = "0") val paywalled: Boolean = false,
    /** Words in [textContent]; 0 when the full text isn't downloaded yet. Drives the reading time. */
    @ColumnInfo(defaultValue = "0") val wordCount: Int = 0,
    /** Starred as a favourite; the Library and Archive can show only these. */
    @ColumnInfo(defaultValue = "0") val starred: Boolean = false,
    /** Archived on purpose without exporting: "Export unexported archive" leaves it out. */
    @ColumnInfo(defaultValue = "0") val skipExport: Boolean = false,
)

/** Articles read from a file have an address like `local:<hash>/<file name>` instead of a web link. */
const val LOCAL_PREFIX = "local:"

fun isLocalUrl(url: String) = url.startsWith(LOCAL_PREFIX)

fun localFileName(url: String) = url.removePrefix(LOCAL_PREFIX).substringAfter('/')

/** Light row for lists (no article body). Columns must match [SUMMARY_COLS]. */
data class ArticleSummary(
    val id: Long,
    val url: String,
    val feedId: Long?,
    val title: String,
    val author: String?,
    val siteName: String?,
    val summary: String?,
    val publishedAt: Long?,
    val addedAt: Long,
    val stateAt: Long,
    val state: Int,
    val isRead: Boolean,
    val exportedAt: Long?,
    val scrollProgress: Float,
    val wordCount: Int,
    /** Preview picture shown beside the title in lists. */
    val imageUrl: String?,
    val starred: Boolean,
    val skipExport: Boolean,
)

const val SUMMARY_COLS =
    "id, url, feedId, title, author, siteName, summary, publishedAt, addedAt, stateAt, state, isRead, exportedAt, scrollProgress, wordCount, imageUrl, starred, skipExport"

/** Average adult silent reading speed for non-fiction, in words per minute. */
const val WORDS_PER_MINUTE = 230

private val WORD = Regex("""[\p{L}\p{N}]+(?:['’\-][\p{L}\p{N}]+)*""")

/** Counts words: runs of letters or digits, keeping "don't" and "well-known" as one word. */
fun countWords(text: String?): Int = if (text.isNullOrBlank()) 0 else WORD.findAll(text).count()

/** "7 min read", or null when the article has no text yet. */
fun readingTime(words: Int): String? =
    if (words <= 0) null else "${maxOf(1, Math.round(words.toDouble() / WORDS_PER_MINUTE).toInt())} min read"

/** Id and text of an article whose word count hasn't been worked out yet. */
data class TextRow(val id: Long, val textContent: String)

@Entity(
    tableName = "highlights",
    foreignKeys = [ForeignKey(
        entity = Article::class,
        parentColumns = ["id"],
        childColumns = ["articleId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("articleId")],
)
data class Highlight(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val articleId: Long,
    /** The highlighted text, plus some surrounding text so it can be found again in the page. */
    val text: String,
    val prefix: String = "",
    val suffix: String = "",
    /** Character offset in the article text; used for ordering and to pick between repeats. */
    val position: Int = 0,
    val note: String = "",
    val color: String = "yellow",
    val createdAt: Long = System.currentTimeMillis(),
)
