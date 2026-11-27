package app.marginalia.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import app.marginalia.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** Writes articles as Markdown notes into the folder chosen in Settings (or shares them). */
object Exporter {
    private val repo get() = App.instance.repo
    private val prefs get() = App.instance.prefs

    fun rememberFolder(ctx: Context, uri: Uri) {
        ctx.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        prefs.exportTreeUri = uri.toString()
    }

    fun folderName(ctx: Context): String? = prefs.exportTreeUri?.let {
        runCatching { DocumentFile.fromTreeUri(ctx, Uri.parse(it))?.name }.getOrNull() ?: "(folder no longer available)"
    }

    private suspend fun markdownFor(id: Long): Pair<String, String> {
        val a = repo.get(id) ?: error("Article not found.")
        val hs = repo.highlightList(id)
        return MarkdownBuilder.fileName(a) to MarkdownBuilder.build(a, hs, prefs.defaultTags, prefs.includeFullText)
    }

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
            Result.success(file.name ?: name)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Exports every archived article that hasn't been exported. Returns (ok, total). */
    suspend fun exportPending(ctx: Context): Pair<Int, Int> {
        val ids = repo.archivedNotExported()
        var ok = 0
        for (id in ids) if (exportToFolder(ctx, id).isSuccess) ok++
        return ok to ids.size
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
