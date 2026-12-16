package app.marginalia

import android.app.Application
import android.os.SystemClock
import android.widget.Toast
import androidx.room.Room
import app.marginalia.data.AppDatabase
import app.marginalia.data.Prefs
import app.marginalia.data.Repository
import app.marginalia.export.Exporter
import app.marginalia.work.RefreshWorker
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

class App : Application() {
    lateinit var repo: Repository
        private set
    lateinit var prefs: Prefs
        private set

    /** For work that should outlive a screen (saving progress, imports). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        instance = this
        PDFBoxResourceLoader.init(applicationContext)
        val db = Room.databaseBuilder(this, AppDatabase::class.java, "marginalia.db")
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5)
            .build()
        prefs = Prefs(this)
        repo = Repository(db) { prefs.inboxAddress }
        RefreshWorker.schedule(this, prefs.backgroundRefresh)
        appScope.launch { runCatching { repo.backfillWordCounts() } }
    }

    private var lastInboxCheck = 0L

    /** Collects links from the desktop inbox when the app comes to the front (at most once a minute). */
    fun checkInboxSoon() {
        val now = SystemClock.elapsedRealtime()
        if (prefs.inboxAddress == null || (lastInboxCheck != 0L && now - lastInboxCheck < 60_000)) return
        lastInboxCheck = now
        appScope.launch {
            val saved = try {
                repo.checkInbox() ?: 0
            } catch (e: CancellationException) {
                throw e
            } catch (ignored: Exception) {
                0 // Settings > Desktop inbox > Check now shows the error
            }
            if (saved > 0) {
                val msg = if (saved == 1) "1 link from your desktop saved" else "$saved links from your desktop saved"
                withContext(Dispatchers.Main) { Toast.makeText(this@App, msg, Toast.LENGTH_SHORT).show() }
            }
            val sent = Exporter.sendQueued()
            if (sent > 0) {
                val msg = if (sent == 1) "1 waiting note sent to Google Drive" else "$sent waiting notes sent to Google Drive"
                withContext(Dispatchers.Main) { Toast.makeText(this@App, msg, Toast.LENGTH_SHORT).show() }
            }
        }
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
