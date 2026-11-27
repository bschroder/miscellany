package app.marginalia.export

import app.marginalia.data.Article
import app.marginalia.data.Highlight
import app.marginalia.data.isLocalUrl
import app.marginalia.data.localFileName
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Builds the Obsidian note for an article. Pure Kotlin so it can be unit tested. */
object MarkdownBuilder {
    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    private fun date(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dateFmt)

    private fun yaml(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace(Regex("\\s+"), " ").trim() + "\""

    fun fileName(a: Article): String {
        val base = a.title
            .replace(Regex("""[\\/:*?"<>|#^\[\]]"""), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(120)
            .trimEnd('.', ' ')
        return (base.ifEmpty { "Article ${a.id}" }) + ".md"
    }

    fun tags(defaultTags: String, articleTags: String): List<String> =
        (defaultTags.split(',') + articleTags.split(','))
            .map { it.trim().trimStart('#').replace(Regex("\\s+"), "-") }
            .filter { it.isNotEmpty() }
            .distinct()

    fun build(
        a: Article,
        highlights: List<Highlight>,
        defaultTags: String,
        includeFullText: Boolean,
        exportedAt: Long = System.currentTimeMillis(),
    ): String = buildString {
        appendLine("---")
        appendLine("title: ${yaml(a.title)}")
        a.author?.let { appendLine("author: ${yaml(it)}") }
        a.siteName?.let { appendLine("site: ${yaml(it)}") }
        val fromFile = isLocalUrl(a.url)
        appendLine("source: ${yaml(if (fromFile) localFileName(a.url) else a.url)}")
        a.publishedAt?.let { appendLine("published: ${date(it)}") }
        appendLine("saved: ${date(a.addedAt)}")
        appendLine("exported: ${date(exportedAt)}")
        val tagList = tags(defaultTags, a.tags)
        if (tagList.isNotEmpty()) {
            appendLine("tags:")
            tagList.forEach { appendLine("  - ${yaml(it)}") }
        }
        appendLine("---")
        appendLine()
        appendLine("# ${a.title.trim()}")
        appendLine()
        val byline = listOfNotNull(a.author, a.publishedAt?.let { date(it) }).joinToString(", ")
        val source = if (fromFile) "File: ${localFileName(a.url)}" else "[${(a.siteName ?: "Source").replace("]", "")}](${a.url})"
        appendLine(source + if (byline.isNotEmpty()) " · $byline" else "")
        appendLine()

        if (a.note.isNotBlank()) {
            appendLine("## Notes")
            appendLine()
            appendLine(a.note.trim())
            appendLine()
        }

        // Notes on highlights become Markdown footnotes: a numbered link after the passage,
        // with the note itself at the bottom of the file.
        val footnotes = mutableListOf<String>()
        if (highlights.isNotEmpty()) {
            appendLine("## Highlights")
            appendLine()
            for (h in highlights.sortedBy { it.position }) {
                val lines = h.text.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("") }
                val ref = if (h.note.isNotBlank()) {
                    footnotes += h.note.trim()
                    "[^${footnotes.size}]"
                } else ""
                lines.forEachIndexed { i, line ->
                    appendLine(("> $line" + if (i == lines.lastIndex) ref else "").trimEnd())
                }
                appendLine()
            }
        }

        if (includeFullText && a.contentHtml != null) {
            appendLine("## Full text")
            appendLine()
            appendLine(HtmlToMarkdown.convert(a.contentHtml, a.url))
            appendLine()
        }

        if (footnotes.isNotEmpty()) {
            appendLine()
            footnotes.forEachIndexed { i, note -> appendLine(footnote(i + 1, note)) }
        }
    }.trimEnd() + "\n"

    /** `[^n]: text`; later lines and paragraphs are indented so they stay in the footnote. */
    private fun footnote(n: Int, note: String): String {
        val lines = note.lines().map { it.trimEnd() }
        return buildString {
            append("[^").append(n).append("]: ").append(lines.first())
            for (line in lines.drop(1)) {
                append('\n')
                if (line.isNotBlank()) append("    ").append(line)
            }
        }
    }
}

/** Small HTML to Markdown converter for cleaned article HTML. */
object HtmlToMarkdown {
    private val skip = setOf("script", "style", "noscript", "iframe", "svg", "button", "form", "input", "select")
    private val blocks = setOf(
        "p", "div", "section", "article", "main", "header", "footer", "figure", "aside", "center",
        "dl", "dd", "dt", "details", "summary", "picture", "address", "body",
    )

    fun convert(html: String, baseUri: String): String {
        val body = Jsoup.parseBodyFragment(html, baseUri).body()
        return render(body)
            .lines().joinToString("\n") { it.trimEnd() }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private fun children(e: Element): String = e.childNodes().joinToString("") { render(it) }

    private fun render(n: Node): String = when (n) {
        is TextNode -> n.text()
        is Element -> element(n)
        else -> ""
    }

    private fun block(s: String): String {
        val t = s.trim()
        return if (t.isEmpty()) "" else "\n\n$t\n\n"
    }

    private fun wrap(s: String, mark: String): String {
        val t = s.trim()
        if (t.isEmpty()) return s
        val lead = if (s.startsWith(" ")) " " else ""
        val trail = if (s.endsWith(" ")) " " else ""
        return "$lead$mark$t$mark$trail"
    }

    private fun element(e: Element): String {
        val tag = e.normalName()
        return when {
            tag in skip -> ""
            tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6' -> {
                // Article headings sit under the note's "## Full text", so start at ###.
                val level = minOf(6, tag[1].digitToInt() + 2)
                val text = children(e).replace(Regex("\\s+"), " ").trim()
                if (text.isEmpty()) "" else "\n\n${"#".repeat(level)} $text\n\n"
            }
            tag in blocks -> block(children(e))
            tag == "br" -> "\n"
            tag == "hr" -> "\n\n---\n\n"
            tag == "strong" || tag == "b" -> wrap(children(e), "**")
            tag == "em" || tag == "i" || tag == "cite" -> wrap(children(e), "*")
            tag == "del" || tag == "s" || tag == "strike" -> wrap(children(e), "~~")
            tag == "mark" -> wrap(children(e), "==")
            tag == "code" -> if (e.text().isBlank()) "" else "`${e.text()}`"
            tag == "pre" -> "\n\n```\n${e.wholeText().trimEnd()}\n```\n\n"
            tag == "a" -> {
                val href = e.absUrl("href")
                val text = children(e)
                when {
                    text.isBlank() -> text
                    href.isBlank() || href.startsWith("javascript", true) -> text
                    else -> wrapLink(text, href)
                }
            }
            tag == "img" -> {
                val src = e.absUrl("src")
                if (src.isBlank() || src.startsWith("data:")) "" else "![${e.attr("alt").replace("]", "").trim()}]($src)"
            }
            tag == "blockquote" -> block(children(e).trim().lines().joinToString("\n") { "> $it".trimEnd() })
            tag == "ul" || tag == "ol" -> list(e)
            tag == "li" -> block(children(e))
            tag == "figcaption" -> block(wrap(children(e), "*"))
            tag == "table" -> table(e)
            else -> children(e)
        }
    }

    private fun wrapLink(text: String, href: String): String {
        val t = text.trim()
        val lead = if (text.startsWith(" ")) " " else ""
        val trail = if (text.endsWith(" ")) " " else ""
        return "$lead[${t.replace("]", "\\]")}](${href.replace(" ", "%20").replace(")", "%29")})$trail"
    }

    private fun list(e: Element): String {
        val ordered = e.normalName() == "ol"
        var n = 1
        val sb = StringBuilder("\n\n")
        for (li in e.children()) {
            if (li.normalName() != "li") continue
            val content = children(li).trim().replace(Regex("\n{2,}"), "\n")
            val marker = if (ordered) "${n++}. " else "- "
            val indent = " ".repeat(marker.length)
            val lines = content.lines()
            sb.append(marker).append(lines.first()).append('\n')
            lines.drop(1).forEach { sb.append(if (it.isBlank()) "" else indent + it).append('\n') }
        }
        return sb.append('\n').toString()
    }

    private fun table(e: Element): String {
        val rows = e.select("tr").map { tr ->
            tr.children()
                .filter { it.normalName() == "td" || it.normalName() == "th" }
                .map { children(it).replace(Regex("\\s+"), " ").trim().replace("|", "\\|") }
        }.filter { it.isNotEmpty() }
        if (rows.isEmpty()) return block(children(e))
        val width = rows.maxOf { it.size }
        val sb = StringBuilder("\n\n")
        rows.forEachIndexed { i, row ->
            val cells = row + List(width - row.size) { "" }
            sb.append("| ").append(cells.joinToString(" | ")).append(" |\n")
            if (i == 0) sb.append("|").append(" --- |".repeat(width)).append('\n')
        }
        return sb.append('\n').toString()
    }
}
