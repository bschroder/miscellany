package app.marginalia.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface FeedDao {
    @Query("SELECT * FROM feeds ORDER BY title COLLATE NOCASE")
    fun observeAll(): Flow<List<Feed>>

    @Query("SELECT * FROM feeds")
    suspend fun all(): List<Feed>

    @Query("SELECT * FROM feeds WHERE id = :id")
    suspend fun get(id: Long): Feed?

    @Query("SELECT * FROM feeds WHERE url = :url")
    suspend fun byUrl(url: String): Feed?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(feed: Feed): Long

    @Update
    suspend fun update(feed: Feed)

    @Query("DELETE FROM feeds WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ArticleDao {
    @Query(
        "SELECT $SUMMARY_COLS FROM articles WHERE feedId IS NOT NULL " +
            "AND (:feedId IS NULL OR feedId = :feedId) AND (:unreadOnly = 0 OR isRead = 0) " +
            "ORDER BY COALESCE(publishedAt, addedAt) DESC LIMIT 500"
    )
    fun observeFeedItems(feedId: Long?, unreadOnly: Boolean): Flow<List<ArticleSummary>>

    @Query(
        "SELECT $SUMMARY_COLS FROM articles WHERE state = :state AND (:starredOnly = 0 OR starred = 1) " +
            "ORDER BY stateAt DESC"
    )
    fun observeByState(state: Int, starredOnly: Boolean): Flow<List<ArticleSummary>>

    @Query(
        "SELECT $SUMMARY_COLS FROM articles WHERE (:includeFeed = 1 OR state IN (1, 2)) AND (" +
            "title LIKE :q OR textContent LIKE :q OR summary LIKE :q OR note LIKE :q OR tags LIKE :q " +
            "OR siteName LIKE :q OR author LIKE :q " +
            "OR id IN (SELECT articleId FROM highlights WHERE text LIKE :q OR note LIKE :q)) " +
            "ORDER BY stateAt DESC LIMIT 200"
    )
    suspend fun search(q: String, includeFeed: Boolean): List<ArticleSummary>

    @Query("SELECT * FROM articles WHERE id = :id")
    fun observe(id: Long): Flow<Article?>

    @Query("SELECT * FROM articles WHERE id = :id")
    suspend fun get(id: Long): Article?

    @Query("SELECT * FROM articles WHERE url = :url")
    suspend fun byUrl(url: String): Article?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(article: Article): Long

    /** Moving an article clears "archived without exporting"; it is set again only by [archiveWithoutExport]. */
    @Query("UPDATE articles SET state = :state, stateAt = :at, skipExport = 0 WHERE id = :id")
    suspend fun setState(id: Long, state: Int, at: Long)

    @Query("UPDATE articles SET state = 2, stateAt = :at, skipExport = 1 WHERE id = :id")
    suspend fun archiveWithoutExport(id: Long, at: Long)

    @Query("UPDATE articles SET isRead = :read WHERE id = :id")
    suspend fun setRead(id: Long, read: Boolean)

    @Query("UPDATE articles SET isRead = 1 WHERE feedId IS NOT NULL AND (:feedId IS NULL OR feedId = :feedId)")
    suspend fun markAllRead(feedId: Long?)

    @Query("UPDATE articles SET starred = :starred WHERE id = :id")
    suspend fun setStarred(id: Long, starred: Boolean)

    @Query("UPDATE articles SET note = :note WHERE id = :id")
    suspend fun setNote(id: Long, note: String)

    @Query("UPDATE articles SET tags = :tags WHERE id = :id")
    suspend fun setTags(id: Long, tags: String)

    @Query("UPDATE articles SET scrollProgress = :progress WHERE id = :id")
    suspend fun setProgress(id: Long, progress: Float)

    @Query("UPDATE articles SET exportedAt = :at, skipExport = 0 WHERE id = :id")
    suspend fun setExported(id: Long, at: Long)

    @Query("UPDATE articles SET extractError = :error WHERE id = :id")
    suspend fun setError(id: Long, error: String?)

    @Query(
        "UPDATE articles SET title = COALESCE(:title, title), author = COALESCE(:author, author), " +
            "siteName = COALESCE(:siteName, siteName), contentHtml = :html, textContent = :text, " +
            "imageUrl = COALESCE(:imageUrl, imageUrl), publishedAt = COALESCE(publishedAt, :publishedAt), " +
            "summary = COALESCE(:excerpt, summary), paywalled = :paywalled, wordCount = :words, " +
            "extractError = NULL WHERE id = :id"
    )
    suspend fun setContent(
        id: Long, title: String?, author: String?, siteName: String?, html: String, text: String,
        imageUrl: String?, publishedAt: Long?, excerpt: String?, paywalled: Boolean, words: Int,
    )

    @Query("SELECT id, textContent FROM articles WHERE wordCount = 0 AND textContent IS NOT NULL AND textContent != ''")
    suspend fun uncounted(): List<TextRow>

    @Query("UPDATE articles SET wordCount = :words WHERE id = :id")
    suspend fun setWordCount(id: Long, words: Int)

    @Query("UPDATE articles SET paywalled = :paywalled WHERE id = :id")
    suspend fun setPaywalled(id: Long, paywalled: Boolean)

    @Query("DELETE FROM articles WHERE id = :id")
    suspend fun delete(id: Long)

    /** Feed items nobody saved, from a feed being removed. */
    @Query("DELETE FROM articles WHERE feedId = :feedId AND state = 0")
    suspend fun deleteUnsavedFromFeed(feedId: Long)

    @Query("UPDATE articles SET feedId = NULL WHERE feedId = :feedId")
    suspend fun detachFromFeed(feedId: Long)

    /** Old feed items that were never saved. */
    @Query("DELETE FROM articles WHERE state = 0 AND addedAt < :before")
    suspend fun prune(before: Long)

    @Query("SELECT id FROM articles WHERE state = 2 AND exportedAt IS NULL AND skipExport = 0")
    suspend fun archivedNotExported(): List<Long>
}

@Dao
interface HighlightDao {
    @Query("SELECT * FROM highlights WHERE articleId = :articleId ORDER BY position, createdAt")
    fun observeFor(articleId: Long): Flow<List<Highlight>>

    @Query("SELECT * FROM highlights WHERE articleId = :articleId ORDER BY position, createdAt")
    suspend fun forArticle(articleId: Long): List<Highlight>

    @Insert
    suspend fun insert(h: Highlight): Long

    @Update
    suspend fun update(h: Highlight)

    @Query("DELETE FROM highlights WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM highlights WHERE articleId = :articleId")
    suspend fun deleteFor(articleId: Long)
}
