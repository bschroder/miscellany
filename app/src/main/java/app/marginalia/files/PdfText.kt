package app.marginalia.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.marginalia.net.Extracted
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.IOException

/** Text from PDFs (PdfBox-Android). Scanned PDFs have no text layer and can't be read. */
object PdfText {
    fun extract(bytes: ByteArray): Extracted {
        val doc = try {
            PDDocument.load(bytes)
        } catch (e: InvalidPasswordException) {
            throw IOException("This PDF is password protected.", e)
        } catch (e: Exception) {
            throw IOException("Couldn't open the PDF (${e.message ?: e.javaClass.simpleName}).", e)
        }
        doc.use {
            val stripper = PDFTextStripper().apply {
                paragraphEnd = "\n\n"
                pageEnd = "\n\n"
                lineSeparator = "\n"
            }
            val text = stripper.getText(it)
            if (text.trim().length < 40) {
                throw IOException("This PDF has no text to read. It is probably a scan or made of images.")
            }
            val html = FileText.pdfTextToHtml(text)
            val info = it.documentInformation
            val plain = org.jsoup.Jsoup.parse(html).text()
            return Extracted(
                title = info?.title?.trim()?.takeIf { t -> t.isNotEmpty() && !t.startsWith("Microsoft Word - ") && !t.equals("untitled", true) },
                author = info?.author?.trim()?.takeIf { a -> a.isNotEmpty() },
                siteName = null,
                html = html,
                text = plain,
                imageUrl = null,
                published = info?.creationDate?.timeInMillis,
                excerpt = null,
            )
        }
    }
}

/** Reads a file the user picked or shared (content:// address). */
object Picker {
    private const val MAX_BYTES = 60L * 1024 * 1024

    fun read(ctx: Context, uri: Uri): PickedFile {
        val cr = ctx.contentResolver
        var name: String? = null
        var size: Long? = null
        runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0)
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        if ((size ?: 0) > MAX_BYTES) throw IOException("The file is too large (over 60 MB).")
        val bytes = cr.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_BYTES) throw IOException("The file is too large (over 60 MB).")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: throw IOException("Couldn't open the file.")
        val fileName = name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        return PickedFile(fileName, cr.getType(uri), bytes)
    }

    /** Types offered in the file picker. */
    val MIME_TYPES = arrayOf(
        "application/pdf",
        "application/epub+zip",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "text/*",
        "application/xhtml+xml",
        "application/octet-stream",
    )
}
