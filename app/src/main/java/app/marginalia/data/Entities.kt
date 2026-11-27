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
)

const val SUMMARY_COLS =
    "id, url, feedId, title, author, siteName, summary, publishedAt, addedAt, stateAt, state, isRead, exportedAt, scrollProgress"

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
