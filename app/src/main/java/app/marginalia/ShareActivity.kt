package app.marginalia

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.IntentCompat
import app.marginalia.files.Picker
import app.marginalia.net.Inbox
import app.marginalia.net.Urls
import app.marginalia.work.SaveUrlWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Target of Android's Share menu and "Open with": saves the shared link or file and closes straight away.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stream = intent?.let { IntentCompat.getParcelableExtra(it, Intent.EXTRA_STREAM, Uri::class.java) }
        val viewed = if (intent?.action == Intent.ACTION_VIEW) intent?.data else null
        // A shared link wins over any attached preview image or file.
        val sharedLink = intent?.getStringExtra(Intent.EXTRA_TEXT)?.let { Urls.findIn(it) }
        val fileUri = if (sharedLink != null) null else stream ?: viewed
        if (fileUri != null) {
            saveFile(fileUri)
        } else {
            val url = sharedLink ?: Urls.findIn(intent?.dataString.orEmpty())
            val inbox = url?.let { Inbox.addressFrom(it) }
            if (inbox != null) {
                // The desktop inbox's own address: connect to it instead of saving it as an article.
                App.instance.prefs.inboxAddress = inbox
                toast("Desktop inbox connected")
                App.instance.checkInboxSoon()
            } else if (url == null) {
                toast("No link found to save")
            } else {
                SaveUrlWorker.enqueue(applicationContext, url)
                toast("Saved to Miscellany")
            }
        }
        finish()
    }

    private fun saveFile(uri: Uri) {
        // Read the file now: the permission to open it ends when this screen closes.
        val file = try {
            Picker.read(this, uri)
        } catch (e: Exception) {
            toast("Couldn't open the file: ${e.message}")
            return
        }
        toast("Saving ${file.name} to Miscellany…")
        val app = App.instance
        app.appScope.launch {
            val msg = try {
                app.repo.importFile(file)
                "Saved ${file.name} to the Library"
            } catch (e: Exception) {
                "Couldn't read ${file.name}: ${e.message}"
            }
            withContext(Dispatchers.Main) { Toast.makeText(app, msg, Toast.LENGTH_LONG).show() }
        }
    }

    private fun toast(msg: String) = Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
}
