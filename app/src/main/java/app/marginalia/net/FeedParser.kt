package app.marginalia.net

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.IOException

data class ParsedFeed(val title: String?, val siteUrl: String?, val items: List<ParsedItem>)

data class ParsedItem(
    val title: String?,
    val link: String?,
    val guid: String?,
    val published: Long?,
    val summaryHtml: String?,
    val contentHtml: String?,
    val author: String?,
    val imageUrl: String?,
)

/**
 * RSS 2.0, RSS 1.0 (RDF) and Atom. Uses jsoup's lenient XML parser, so feeds with
 * stray HTML entities or minor breakage still parse.
 */
object FeedParser {
    fun looksLikeFeed(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 4000), Charsets.ISO_8859_1).lowercase()
        return "<rss" in head || "<feed" in head || "<rdf:rdf" in head
    }

    fun parse(bytes: ByteArray, baseUrl: String): ParsedFeed {
        // Skip anything before the first '<' (BOMs, blank lines) that would upset the XML declaration.
        val start = bytes.indexOfFirst { it == '<'.code.toByte() }.coerceAtLeast(0)
        val doc = Jsoup.parse(ByteArrayInputStream(bytes, start, bytes.size - start), null, baseUrl, Parser.xmlParser())
        val root = doc.children().firstOrNull { it.normalName() in setOf("rss", "feed", "rdf:rdf") }
            ?: throw IOException("This isn't an RSS or Atom feed.")
        val channel = if (root.normalName() == "rss") root.children().firstOrNull { it.normalName() == "channel" } ?: root else root
        val title = channel.children().firstOrNull { it.normalName() == "title" }?.text()?.trim()
        val siteUrl = linkOf(channel)
        val items = root.allElements
            .filter { it.normalName() == "item" || it.normalName() == "entry" }
            .map { parseItem(it) }
        return ParsedFeed(title, siteUrl, items)
    }

    private fun linkOf(el: Element): String? {
        for (c in el.children()) {
            if (c.normalName() != "link") continue
            val href = c.attr("href")
            if (href.isNotBlank()) {
                val rel = c.attr("rel")
                if (rel.isBlank() || rel == "alternate") return href.trim()
            } else if (c.text().isNotBlank()) {
                return c.text().trim()
            }
        }
        return null
    }

    private fun inner(el: Element): String =
        if (el.children().isNotEmpty()) el.html() else el.wholeText()

    private fun parseItem(item: Element): ParsedItem {
        var title: String? = null
        var guid: String? = null
        var published: Long? = null
        var updated: Long? = null
        var summary: String? = null
        var content: String? = null
        var author: String? = null
        var image: String? = null

        fun imageFrom(c: Element) {
            if (image != null) return
            val url = c.attr("url").ifBlank { c.attr("href") }
            if (url.isBlank()) return
            val type = c.attr("type")
            val name = c.normalName()
            if (name == "media:thumbnail" || name == "itunes:image" || type.startsWith("image") || c.attr("medium") == "image") {
                image = url
            }
        }

        for (c in item.children()) {
            when (c.normalName()) {
                "title" -> if (title == null) title = c.text().trim()
                "guid", "id" -> guid = c.text().trim()
                "pubdate", "published", "dc:date", "issued" -> published = Dates.parse(c.text()) ?: published
                "updated", "modified" -> updated = Dates.parse(c.text())
                "description", "summary" -> if (summary == null) summary = inner(c)
                "content:encoded", "content" -> if (content == null || c.normalName() == "content:encoded") content = inner(c)
                "author", "dc:creator" -> if (author == null) {
                    author = (c.children().firstOrNull { it.normalName() == "name" }?.text() ?: c.text()).trim().ifBlank { null }
                }
                "media:thumbnail", "media:content", "enclosure", "itunes:image" -> imageFrom(c)
                "media:group" -> c.children().forEach { imageFrom(it) }
            }
        }
        val link = linkOf(item)
        return ParsedItem(
            title = title,
            link = link,
            guid = guid,
            published = published ?: updated,
            summaryHtml = summary?.trim()?.ifBlank { null },
            contentHtml = content?.trim()?.ifBlank { null },
            author = author,
            imageUrl = image ?: Images.firstIn(content ?: summary, link.orEmpty()),
        )
    }

    /** Feed URLs from an OPML export (another reader's subscription list). */
    fun opmlFeedUrls(text: String): List<String> {
        val doc = Jsoup.parse(text, "", Parser.xmlParser())
        return doc.allElements
            .filter { it.normalName() == "outline" }
            .mapNotNull { o -> o.attributes().firstOrNull { it.key.equals("xmlUrl", ignoreCase = true) }?.value?.trim() }
            .filter { it.startsWith("http") }
            .distinct()
    }
}
