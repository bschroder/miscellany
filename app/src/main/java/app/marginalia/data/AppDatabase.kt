package app.marginalia.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [Feed::class, Article::class, Highlight::class], version = 5, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun feeds(): FeedDao
    abstract fun articles(): ArticleDao
    abstract fun highlights(): HighlightDao

    companion object {
        /** Adds the paywall flag. Keeps all saved articles, highlights and notes. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE articles ADD COLUMN paywalled INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Adds the word count behind the reading time; existing articles are counted on the next start. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE articles ADD COLUMN wordCount INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Adds the star (favourite) flag. Keeps all saved articles, highlights and notes. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE articles ADD COLUMN starred INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Adds the "archived without exporting" flag. Keeps all saved articles, highlights and notes. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE articles ADD COLUMN skipExport INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
