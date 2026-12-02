package app.marginalia.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import app.marginalia.App
import app.marginalia.net.Inbox
import app.marginalia.net.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Writes articles as Markdown notes: into the folder chosen in Settings, or to Google Drive through the desktop
 * inbox (Settings > Send notes to Google Drive). Notes can also be shared.
 */
object Exporter {
    private val repo get() = App.instance.repo
    private val prefs get() = App.instance.prefs

    /** A Drive export that couldn't reach the inbox. The note is queued and sent later by [sendQueued]. */
    class QueuedException : Exception("No connection. The note will be sent to Google Drive when you're online.")

    fun rememberFolder(ctx: Context, uri: Uri) {
        ctx.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        prefs.exportTreeUri = uri.toString()
    }

    fun folderName(ctx: Context): String? = prefs.exportTreeUri?.let {
        runCatching { DocumentFile.fromTreeUri(ctx, Uri.parse(it))?.name }.getOrNull() ?: "(folder no longer available)"
    }

    /** True when an export can run without asking anything first. */
    fun ready(): Boolean = if (prefs.exportToDrive) prefs.inboxAddress != null else prefs.exportTreeUri != null

    private suspend fun markdownFor(id: Long): Pair<String, String> {
        val a = repo.get(id) ?: error("Article not found.")
        val hs = repo.highlightList(id)
        return MarkdownBuilder.fileName(a) to MarkdownBuilder.build(a, hs, prefs.defaultTags, prefs.includeFullText)
    }

    /** Exports one article to wherever Settings says. Returns the file name. */
    suspend fun export(ctx: Context, id: Long): Result<String> =
        if (prefs.exportToDrive) exportToDrive(id) else exportToFolder(ctx, id)

    /** Writes (or overwrites) the note for one article. Returns the file name. */
    suspend fun exportToFolder(ctx: Context, id: Long): Result<String> = withContext(Dispatchers.IO) {
        try {
            val tree = prefs.exportTreeUri ?: error("Choose an export folder first.")
            val dir = DocumentFile.fromTreeUri(ctx, Uri.parse(tree)) ?: error("The export folder isn't available.")
            if (!dir.canWrite()) error("Can't write to the export folder. Choose it again in Settings.")
            val (name, md) = markdownFor(id)
            val file = dir.findFile(name)
                ?: dir.createFile("application/octet-stream", name)
                ?: error("Couldn't create $name.")
            val out = runCatching { ctx.contentResolver.openOutputStream(file.uri, "wt") }.getOrNull()
                ?: ctx.contentResolver.openOutputStream(file.uri, "w")
                ?: error("Couldn't open $name for writing.")
            out.use { it.write(md.toByteArray(Charsets.UTF_8)) }
            repo.markExported(id)
            prefs.unqueueDriveExport(id)
            Result.success(file.name ?: name)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Sends the note for one article to the desktop inbox, which saves (or overwrites) it in the Drive folder set in
     * the script. Without a connection the article is queued and the result is a [QueuedException].
     */
    suspend fun exportToDrive(id: Long): Result<String> = withContext(Dispatchers.IO) {
        try {
            val address = prefs.inboxAddress
                ?: error("Set up the desktop inbox first (Settings > Desktop inbox). Notes go to Drive through it.")
            val (name, md) = markdownFor(id)
            val reply = Net.post(Inbox.noteUrl(address, name), "text/plain; charset=utf-8", Inbox.noteBody(md))
            val saved = Inbox.parseSaved(String(reply.bytes, Charsets.UTF_8))
            repo.markExported(id)
            prefs.unqueueDriveExport(id)
            Result.success(saved)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Inbox.InboxException) {
            Result.failure(e)
        } catch (e: IOException) {
            prefs.queueDriveExport(id)
            Result.failure(QueuedException())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private val queueLock = Mutex()

    /**
     * Sends the notes queued while offline. Stops at the first one that still can't get through; a note the inbox
     * refuses stays queued too, so it goes once the script is fixed. Returns how many were sent.
     */
    suspend fun sendQueued(): Int {
        if (!prefs.exportToDrive || prefs.inboxAddress == null) return 0
        return queueLock.withLock {
            var sent = 0
            for (id in prefs.queuedDriveExports) {
                if (repo.get(id) == null) {
                    prefs.unqueueDriveExport(id) // deleted since
                    continue
                }
                if (exportToDrive(id).isSuccess) sent++ else break
            }
            sent
        }
    }

    class BatchResult(val exported: Int, val total: Int, val queued: Int)

    /** Exports every archived article that hasn't been exported. */
    suspend fun exportPending(ctx: Context): BatchResult {
        val ids = repo.archivedNotExported()
        var ok = 0
        var queued = 0
        for (id in ids) {
            val result = export(ctx, id)
            if (result.isSuccess) ok++ else if (result.exceptionOrNull() is QueuedException) queued++
        }
        return BatchResult(ok, ids.size, queued)
    }

    /** Writes the note to the app cache and returns a shareable content:// URI. */
    suspend fun shareableFile(ctx: Context, id: Long): Uri = withContext(Dispatchers.IO) {
        val (name, md) = markdownFor(id)
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val f = File(dir, name)
        f.writeText(md, Charsets.UTF_8)
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    }
}
