package app.marginalia.files

import app.marginalia.net.Extracted
import app.marginalia.net.Extractor
import app.marginalia.net.HtmlClean
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream

/** A file picked or shared into the app. */
class PickedFile(val name: String, val mime: String?, val bytes: ByteArray)

enum class FileKind(val label: String) {
    PDF("PDF"), DOCX("Word document"), EPUB("EPUB book"), HTML("Web page file"), MARKDOWN("Markdown file"), TEXT("Text file"),
}

/** Turns files into reader HTML. Everything except PDF is pure Kotlin, so it can be unit tested. */
object FileText {
    const val SUPPORTED = "PDF, Word (.docx), EPUB, HTML, Markdown and text files"

    /** Room reads a whole row at once, and Android limits that to about 2 MB. */
    private const val MAX_STORED_BYTES = 1_800_000
    private const val MAX_UNZIPPED_BYTES = 80L * 1024 * 1024
    private const val PLACEHOLDER_BASE = "https://file.invalid/"

    /** Reads any supported file. PDFs need the Android PDF library, see [PdfText]. */
    fun read(f: PickedFile, pdf: (ByteArray) -> Extracted = PdfText::extract): Extracted {
        val kind = kind(f.name, f.mime, f.bytes)
            ?: throw IOException("Can't read this kind of file (${f.name}). Miscellany reads $SUPPORTED.")
        val r = when (kind) {
            FileKind.PDF -> pdf(f.bytes)
            FileKind.DOCX -> fromDocx(f.bytes)
            FileKind.EPUB -> fromEpub(f.bytes)
            FileKind.HTML -> fromHtmlFile(decode(f.bytes))
            FileKind.MARKDOWN -> fromMarkdown(decode(f.bytes))
            FileKind.TEXT -> fromPlainText(decode(f.bytes))
        }
        if (r.text.isBlank()) throw IOException("Found no text in ${f.name}.")
        val size = r.html.toByteArray().size + r.text.toByteArray().size
        if (size > MAX_STORED_BYTES) {
            throw IOException("${f.name} is too long for the reader (about ${r.text.length / 1000}k characters; the limit is about 700k).")
        }
        val fallbackTitle = f.name.substringBeforeLast('.').ifBlank { f.name }
        return r.copy(
            title = r.title?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackTitle,
            siteName = r.siteName?.takeIf { it.isNotBlank() } ?: kind.label,
            excerpt = r.excerpt ?: r.text.take(300),
        )
    }

    fun kind(name: String, mime: String?, bytes: ByteArray): FileKind? {
        val ext = name.substringAfterLast('.', "").lowercase()
        val m = mime.orEmpty().lowercase()
        if (startsWith(bytes, "%PDF") || ext == "pdf" || m == "application/pdf") return FileKind.PDF
        if (startsWith(bytes, "PK\u0003\u0004")) {
            val names = zipNames(bytes)
            return when {
                "word/document.xml" in names -> FileKind.DOCX
                "META-INF/container.xml" in names -> FileKind.EPUB
                else -> null
            }
        }
        if (ext in setOf("htm", "html", "xhtml") || m == "text/html" || m == "application/xhtml+xml") return FileKind.HTML
        if (ext in setOf("md", "markdown", "mdown") || "markdown" in m) return FileKind.MARKDOWN
        if (ext == "txt" || m == "text/plain") return FileKind.TEXT
        if (!looksLikeText(bytes)) return null
        val head = decode(bytes.copyOf(minOf(bytes.size, 4096))).trimStart().lowercase()
        return if (head.startsWith("<") && ("<html" in head || "<body" in head || "<!doctype html" in head)) FileKind.HTML
        else if (m.startsWith("text/") || ext.isEmpty() || ext == "text") FileKind.TEXT
        else null
    }

    // ---- plain text and Markdown ----

    fun fromPlainText(text: String): Extracted {
        val html = paragraphs(text).joinToString("") { lines ->
            val hardWrapped = lines.size > 1 &&
                lines.dropLast(1).count { it.trim().length >= 40 } >= (lines.size - 1) * 0.8
            val body = if (hardWrapped) lines.joinToString(" ") { esc(it.trim()) } else lines.joinToString("<br>") { esc(it.trim()) }
            "<p>$body</p>"
        }
        return result(null, null, null, html)
    }

    /** PDF text comes as lines; join them back into paragraphs and undo end-of-line hyphenation. */
    fun pdfTextToHtml(text: String): String = paragraphs(text)
        .filterNot { lines -> lines.size == 1 && lines[0].trim().matches(Regex("""(page\s*)?\d{1,4}(\s*(/|of)\s*\d{1,4})?""", RegexOption.IGNORE_CASE)) }
        .joinToString("") { lines ->
            val sb = StringBuilder()
            lines.map { it.trim() }.forEachIndexed { i, line ->
                if (i > 0) {
                    val prev = sb.lastOrNull()
                    if (prev == '-' && line.firstOrNull()?.isLowerCase() == true) sb.setLength(sb.length - 1) else sb.append(' ')
                }
                sb.append(line)
            }
            "<p>${esc(sb.toString())}</p>"
        }

    fun fromMarkdown(source: String): Extracted {
        var text = source.replace("\r\n", "\n").replace('\r', '\n')
        var title: String? = null
        var author: String? = null
        // YAML front matter.
        Regex("""\A---\n(.*?)\n---\n""", RegexOption.DOT_MATCHES_ALL).find(text)?.let { fm ->
            fun field(k: String) = Regex("""(?m)^$k:\s*["']?(.+?)["']?\s*$""").find(fm.groupValues[1])?.groupValues?.get(1)
            title = field("title")
            author = field("author")
            text = text.substring(fm.range.last + 1)
        }
        val out = StringBuilder()
        val para = mutableListOf<String>()
        var list: String? = null
        val quote = mutableListOf<String>()
        fun flushPara() {
            if (para.isNotEmpty()) out.append("<p>").append(inline(para.joinToString(" ") { it.trim() })).append("</p>")
            para.clear()
        }
        fun flushList() {
            list?.let { out.append("</$it>") }
            list = null
        }
        fun flushQuote() {
            if (quote.isNotEmpty()) out.append("<blockquote><p>").append(quote.joinToString("<br>") { inline(it) }).append("</p></blockquote>")
            quote.clear()
        }
        fun flushAll() { flushPara(); flushList(); flushQuote() }

        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trim()
            val heading = Regex("""^(#{1,6})\s+(.*?)\s*#*$""").find(t)
            val bullet = Regex("""^([-*+]|\d{1,3}[.)])\s+(.*)$""").find(t)
            when {
                t.startsWith("```") || t.startsWith("~~~") -> {
                    flushAll()
                    val fence = t.take(3)
                    val code = mutableListOf<String>()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith(fence)) code += lines[i++]
                    out.append("<pre><code>").append(esc(code.joinToString("\n"))).append("</code></pre>")
                }
                t.isEmpty() -> flushAll()
                heading != null -> {
                    flushAll()
                    val level = heading.groupValues[1].length
                    val h = heading.groupValues[2]
                    if (title == null && level == 1) title = stripInline(h)
                    out.append("<h$level>").append(inline(h)).append("</h$level>")
                }
                t.matches(Regex("""^([-*_])(\s*\1){2,}$""")) -> { flushAll(); out.append("<hr>") }
                t.startsWith(">") -> { flushPara(); flushList(); quote += t.removePrefix(">").trim() }
                bullet != null -> {
                    flushPara(); flushQuote()
                    val tag = if (bullet.groupValues[1].first().isDigit()) "ol" else "ul"
                    if (list != tag) { flushList(); out.append("<$tag>"); list = tag }
                    out.append("<li>").append(inline(bullet.groupValues[2])).append("</li>")
                }
                list != null && line.startsWith("  ") -> {
                    // Continuation of the last list item.
                    out.insert(out.lastIndexOf("</li>"), " " + inline(t))
                }
                else -> { flushList(); flushQuote(); para += line }
            }
            i++
        }
        flushAll()
        return result(title, author, null, out.toString())
    }

    private fun stripInline(s: String) = Jsoup.parse(inline(s)).text()

    /** Inline Markdown: code, images, links, wiki links, bold, italic, highlight. */
    private fun inline(raw: String): String {
        val codes = mutableListOf<String>()
        var s = Regex("`([^`]+)`").replace(raw) { m -> codes += m.groupValues[1]; "\u0000${codes.size - 1}\u0000" }
        s = esc(s)
        s = Regex("""!\[([^\]]*)]\((\S+?)(?:\s+&quot;.*?&quot;)?\)""").replace(s) { m ->
            val src = m.groupValues[2]
            if (src.startsWith("http://") || src.startsWith("https://")) "<img src=\"$src\" alt=\"${m.groupValues[1]}\">" else ""
        }
        s = Regex("""\[([^\]]+)]\((\S+?)(?:\s+&quot;.*?&quot;)?\)""").replace(s) { m ->
            val href = m.groupValues[2]
            if (href.startsWith("http://") || href.startsWith("https://") || href.startsWith("mailto:")) "<a href=\"$href\">${m.groupValues[1]}</a>"
            else m.groupValues[1]
        }
        s = Regex("""\[\[([^\]|]+)\|([^\]]+)]]""").replace(s, "$2")
        s = Regex("""\[\[([^\]]+)]]""").replace(s, "$1")
        s = Regex("""(\*\*|__)(?=\S)(.+?)(?<=\S)\1""").replace(s, "<strong>$2</strong>")
        s = Regex("""(?<![\w*])\*(?=\S)(.+?)(?<=\S)\*(?![\w*])""").replace(s, "<em>$1</em>")
        s = Regex("""(?<!\w)_(?=\S)(.+?)(?<=\S)_(?!\w)""").replace(s, "<em>$1</em>")
        s = Regex("""~~(?=\S)(.+?)(?<=\S)~~""").replace(s, "<del>$1</del>")
        s = Regex("""==(?=\S)(.+?)(?<=\S)==""").replace(s, "<mark>$1</mark>")
        return Regex("\u0000(\\d+)\u0000").replace(s) { m -> "<code>${esc(codes[m.groupValues[1].toInt()])}</code>" }
    }

    // ---- HTML files ----

    fun fromHtmlFile(html: String): Extracted {
        val probe = Jsoup.parse(html)
        val base = probe.selectFirst("link[rel=canonical]")?.attr("href")?.takeIf { it.startsWith("http") }
            ?: probe.selectFirst("meta[property=og:url]")?.attr("content")?.takeIf { it.startsWith("http") }
            ?: PLACEHOLDER_BASE
        val doc = Jsoup.parse(html, base)
        val r = try {
            Extractor.fromDocument(base, doc)
        } catch (e: Exception) {
            // Not an article page (notes, a saved document...): keep the whole body.
            doc.select("script, style, noscript, nav, form, iframe, svg").remove()
            result(doc.title().takeIf { it.isNotBlank() }, null, null, HtmlClean.clean(doc.body().html(), base))
        }
        val site = r.siteName?.takeUnless { base == PLACEHOLDER_BASE && it == "file.invalid" }
        val clean = Jsoup.parseBodyFragment(r.html)
        clean.select("a[href^=$PLACEHOLDER_BASE]").unwrap()
        clean.select("img[src^=$PLACEHOLDER_BASE]").remove()
        return r.copy(siteName = site, html = clean.body().html(), paywalled = false)
    }

    // ---- Word (.docx) ----

    fun fromDocx(bytes: ByteArray): Extracted {
        val files = unzip(bytes) { it == "word/document.xml" || it == "docProps/core.xml" }
        val docXml = files["word/document.xml"] ?: throw IOException("This Word file has no document text.")
        val doc = Jsoup.parse(String(docXml, Charsets.UTF_8), "", Parser.xmlParser())
        val body = doc.selectFirst("w|body") ?: throw IOException("This Word file has no document text.")
        val out = StringBuilder()
        var inList = false
        for (child in body.children()) {
            when (child.tagName()) {
                "w:p" -> {
                    val content = docxRuns(child)
                    val style = child.selectFirst("w|pPr > w|pStyle")?.attr("w:val").orEmpty()
                    val isList = child.selectFirst("w|pPr > w|numPr") != null || style.startsWith("List", true)
                    if (isList && !inList) { out.append("<ul>"); inList = true }
                    if (!isList && inList) { out.append("</ul>"); inList = false }
                    if (content.isBlank()) continue
                    val level = Regex("""(?i)^heading\s?(\d)$""").find(style)?.groupValues?.get(1)?.toInt()
                    when {
                        isList -> out.append("<li>").append(content).append("</li>")
                        style.equals("Title", true) -> out.append("<h1>").append(content).append("</h1>")
                        level != null -> out.append("<h${minOf(level + 1, 6)}>").append(content).append("</h${minOf(level + 1, 6)}>")
                        style.contains("Quote", true) -> out.append("<blockquote><p>").append(content).append("</p></blockquote>")
                        else -> out.append("<p>").append(content).append("</p>")
                    }
                }
                "w:tbl" -> {
                    if (inList) { out.append("</ul>"); inList = false }
                    out.append("<table>")
                    for (tr in child.select("w|tr")) {
                        out.append("<tr>")
                        for (tc in tr.select("w|tc")) {
                            out.append("<td>").append(tc.select("w|p").joinToString("<br>") { docxRuns(it) }).append("</td>")
                        }
                        out.append("</tr>")
                    }
                    out.append("</table>")
                }
            }
        }
        if (inList) out.append("</ul>")
        val core = files["docProps/core.xml"]?.let { Jsoup.parse(String(it, Charsets.UTF_8), "", Parser.xmlParser()) }
        return result(
            core?.selectFirst("dc|title")?.text(),
            core?.selectFirst("dc|creator")?.text()?.takeIf { it.isNotBlank() },
            null,
            out.toString(),
        )
    }

    private fun docxRuns(p: Element): String = buildString {
        for (r in p.select("w|r")) {
            val props = r.selectFirst("w|rPr")
            fun on(tag: String) = props?.selectFirst("w|$tag")?.let { it.attr("w:val") !in setOf("0", "false", "none") } == true
            val text = buildString {
                for (n in r.children()) when (n.tagName()) {
                    "w:t" -> append(esc(n.wholeText()))
                    "w:tab" -> append(' ')
                    "w:br", "w:cr" -> append("<br>")
                }
            }
            if (text.isEmpty()) continue
            var t = text
            if (on("i")) t = "<em>$t</em>"
            if (on("b")) t = "<strong>$t</strong>"
            append(t)
        }
    }.trim()

    // ---- EPUB ----

    fun fromEpub(bytes: ByteArray): Extracted {
        val files = unzip(bytes) { true }
        fun text(name: String) = files[name]?.let { String(it, Charsets.UTF_8) }
        val container = text("META-INF/container.xml") ?: throw IOException("This EPUB has no table of contents.")
        val opfPath = Jsoup.parse(container, "", Parser.xmlParser()).selectFirst("rootfile")?.attr("full-path")
            ?: throw IOException("This EPUB has no table of contents.")
        val opf = Jsoup.parse(text(opfPath) ?: throw IOException("This EPUB is incomplete."), "", Parser.xmlParser())
        val dir = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val manifest = opf.select("manifest > item").associate { it.attr("id") to it.attr("href") }
        val out = StringBuilder()
        for (ref in opf.select("spine > itemref")) {
            val href = manifest[ref.attr("idref")] ?: continue
            val path = normalizePath(dir + URLDecoder.decode(href.substringBefore('#'), "UTF-8"))
            val chapter = text(path) ?: continue
            val body = Jsoup.parse(chapter).body()
            body.select("img, image, svg, script, style").remove()
            out.append(body.html())
        }
        return result(
            opf.selectFirst("metadata > dc|title, dc|title")?.text(),
            opf.selectFirst("metadata > dc|creator, dc|creator")?.text()?.takeIf { it.isNotBlank() },
            null,
            HtmlClean.clean(out.toString(), ""),
        )
    }

    private fun normalizePath(p: String): String {
        val parts = ArrayDeque<String>()
        for (seg in p.split('/')) when (seg) {
            "", "." -> {}
            ".." -> parts.removeLastOrNull()
            else -> parts.addLast(seg)
        }
        return parts.joinToString("/")
    }

    // ---- helpers ----

    private fun result(title: String?, author: String?, site: String?, html: String): Extracted {
        val text = Jsoup.parse(html).text()
        return Extracted(
            title = title?.trim()?.takeIf { it.isNotEmpty() },
            author = author?.trim()?.takeIf { it.isNotEmpty() },
            siteName = site,
            html = html,
            text = text,
            imageUrl = null,
            published = null,
            excerpt = text.take(300).takeIf { it.isNotBlank() },
        )
    }

    /** Groups of non-blank lines separated by blank lines. */
    private fun paragraphs(text: String): List<List<String>> =
        text.replace("\r\n", "\n").replace('\r', '\n').replace("\u000c", "\n\n")
            .split(Regex("""\n[ \t\u00a0]*\n+"""))
            .map { p -> p.lines().filter { it.isNotBlank() } }
            .filter { it.isNotEmpty() }

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun startsWith(bytes: ByteArray, prefix: String) =
        bytes.size >= prefix.length && prefix.indices.all { bytes[it] == prefix[it].code.toByte() }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        val n = minOf(bytes.size, 4096)
        if (n == 0) return false
        // UTF-16 text has NULs; accept it when it has a byte order mark.
        if (bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))) return true
        return (0 until n).none { bytes[it] == 0.toByte() }
    }

    /** UTF-8 (with or without BOM), UTF-16 with BOM, else Windows-1252. */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: java.nio.charset.CharacterCodingException) {
            String(bytes, charset("windows-1252"))
        }
    }

    private fun zipNames(bytes: ByteArray): Set<String> = runCatching {
        val names = mutableSetOf<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) names += (zip.nextEntry ?: break).name
        }
        names
    }.getOrDefault(emptySet())

    private fun unzip(bytes: ByteArray, want: (String) -> Boolean): Map<String, ByteArray> {
        val out = mutableMapOf<String, ByteArray>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory || !want(e.name)) continue
                    val data = zip.readBytes()
                    total += data.size
                    out[e.name] = data
                    if (total > MAX_UNZIPPED_BYTES) break
                }
            }
        } catch (e: IOException) {
            // A damaged end of the archive: use what was read.
            if (out.isEmpty()) throw IOException("Couldn't open the file (${e.message}).", e)
        }
        if (total > MAX_UNZIPPED_BYTES) throw IOException("This file is too large to read.")
        return out
    }
}
