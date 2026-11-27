package app.marginalia

import app.marginalia.data.Article
import app.marginalia.data.Highlight
import app.marginalia.export.HtmlToMarkdown
import app.marginalia.export.MarkdownBuilder
import app.marginalia.files.FileKind
import app.marginalia.files.FileText
import app.marginalia.files.PickedFile
import app.marginalia.net.Dates
import app.marginalia.net.Extracted
import app.marginalia.net.Extractor
import app.marginalia.net.FeedParser
import app.marginalia.net.HtmlClean
import app.marginalia.net.Paywall
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsingTest {

    private val rss = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:dc="http://purl.org/dc/elements/1.1/">
          <channel>
            <title>Example Blog</title>
            <link>https://example.com/</link>
            <item>
              <title>First &amp; best post</title>
              <link>https://example.com/posts/1</link>
              <guid>https://example.com/posts/1</guid>
              <pubDate>Tue, 03 Jun 2025 11:05:30 GMT</pubDate>
              <dc:creator>Jane Doe</dc:creator>
              <description>Short teaser&nbsp;text</description>
              <content:encoded><![CDATA[<p>Full <b>content</b> here.</p><script>alert(1)</script>]]></content:encoded>
            </item>
            <item>
              <title>Second</title>
              <link>/posts/2</link>
              <pubDate>Wed, 4 Jun 2025 09:00:00 +0200</pubDate>
            </item>
          </channel>
        </rss>
    """.trimIndent()

    private val atom = """
        <?xml version="1.0" encoding="utf-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <title>Atom Site</title>
          <link href="https://atom.example/" rel="alternate"/>
          <link href="https://atom.example/feed.xml" rel="self"/>
          <entry>
            <title type="html">Entry &lt;one&gt;</title>
            <link href="https://atom.example/one" rel="alternate"/>
            <id>tag:atom.example,2025:1</id>
            <updated>2025-06-05T10:00:00Z</updated>
            <published>2025-06-04T10:00:00+01:00</published>
            <author><name>Sam Writer</name><uri>https://sam.example</uri></author>
            <content type="html">&lt;p&gt;Hello &lt;em&gt;world&lt;/em&gt;&lt;/p&gt;</content>
          </entry>
        </feed>
    """.trimIndent()

    @Test
    fun parsesRss() {
        val bytes = ("\n\n" + rss).toByteArray()
        assertTrue(FeedParser.looksLikeFeed(bytes))
        val feed = FeedParser.parse(bytes, "https://example.com/feed")
        assertEquals("Example Blog", feed.title)
        assertEquals("https://example.com/", feed.siteUrl)
        assertEquals(2, feed.items.size)
        val first = feed.items[0]
        assertEquals("First & best post", first.title)
        assertEquals("https://example.com/posts/1", first.link)
        assertEquals("Jane Doe", first.author)
        assertNotNull(first.published)
        assertTrue(first.contentHtml!!.contains("<b>content</b>"))
        assertEquals("/posts/2", feed.items[1].link)
        assertNotNull(feed.items[1].published)
    }

    @Test
    fun parsesAtom() {
        val feed = FeedParser.parse(atom.toByteArray(), "https://atom.example/feed.xml")
        assertEquals("Atom Site", feed.title)
        assertEquals("https://atom.example/", feed.siteUrl)
        val e = feed.items.single()
        assertEquals("https://atom.example/one", e.link)
        assertEquals("Sam Writer", e.author)
        assertEquals(Dates.parse("2025-06-04T10:00:00+01:00"), e.published)
        assertTrue(e.contentHtml!!.contains("<em>world</em>"))
    }

    @Test
    fun parsesOpml() {
        val opml = """<opml version="2.0"><body><outline text="Tech"><outline text="A" type="rss" xmlUrl="https://a.example/feed"/><outline text="B" xmlurl="https://b.example/rss"/></outline></body></opml>"""
        assertEquals(listOf("https://a.example/feed", "https://b.example/rss"), FeedParser.opmlFeedUrls(opml))
    }

    @Test
    fun parsesDates() {
        assertNotNull(Dates.parse("Tue, 03 Jun 2025 11:05:30 GMT"))
        assertNotNull(Dates.parse("Tue, 3 Jun 2025 11:05:30 +0000"))
        assertNotNull(Dates.parse("Tue, 03 Jun 2025 11:05:30 EST"))
        assertNotNull(Dates.parse("2025-06-03T11:05:30Z"))
        assertNotNull(Dates.parse("2025-06-03"))
    }

    @Test
    fun cleanRemovesScripts() {
        val clean = HtmlClean.clean("""<p onclick="x()">Hi <img data-src="/a.png" src="data:image/gif;base64,R0"></p><script>bad()</script>""", "https://ex.com/post")
        assertFalse(clean.contains("script"))
        assertFalse(clean.contains("onclick"))
        assertTrue(clean, clean.contains("https://ex.com/a.png"))
    }

    @Test
    fun extractsArticle() {
        val para = "This is a sentence of the real article body that should be kept by the extractor. "
        val html = """
            <html><head><title>Big Story | News Site</title>
            <meta property="og:site_name" content="News Site">
            <meta name="author" content="Alex Reporter">
            <meta property="article:published_time" content="2025-05-01T08:00:00Z"></head>
            <body>
              <nav><a href="/">Home</a> <a href="/about">About</a> <a href="/contact">Contact</a></nav>
              <div class="sidebar"><a href="/x">Related link one</a><a href="/y">Related link two</a></div>
              <article>
                <h1>Big Story</h1>
                <p>${para.repeat(4)}</p>
                <p>${para.repeat(4)}</p>
                <p>Second section with a <a href="/ref">reference</a>. ${para.repeat(3)}</p>
              </article>
              <footer>Copyright footer text</footer>
            </body></html>
        """.trimIndent()
        val r = Extractor.fromHtml("https://news.example/story", html.toByteArray(), "UTF-8")
        assertEquals("News Site", r.siteName)
        assertTrue(r.text.contains("real article body"))
        assertFalse(r.text.contains("Copyright footer"))
        assertTrue(r.html.contains("https://news.example/ref"))
        assertNotNull(r.published)
        assertNotNull(r.title)
    }

    @Test
    fun htmlToMarkdown() {
        val md = HtmlToMarkdown.convert(
            """<h2>Part <em>one</em></h2><p>Some <strong>bold</strong> and <a href="/x">a link</a>.</p>
               <ul><li>Alpha</li><li>Beta<ul><li>Nested</li></ul></li></ul>
               <blockquote><p>Quoted line</p></blockquote><pre><code>val x = 1</code></pre>
               <ol><li>One</li><li>Two</li></ol>""",
            "https://ex.com/post",
        )
        assertTrue(md, md.contains("#### Part *one*"))
        assertTrue(md, md.contains("Some **bold** and [a link](https://ex.com/x)."))
        assertTrue(md, md.contains("- Alpha"))
        assertTrue(md, md.contains("- Beta\n  - Nested"))
        assertTrue(md, md.contains("> Quoted line"))
        assertTrue(md, md.contains("```\nval x = 1\n```"))
        assertTrue(md, md.contains("1. One\n2. Two"))
    }

    @Test
    fun buildsObsidianNote() {
        val a = Article(
            id = 7, url = "https://ex.com/post", title = "A \"quoted\": title/with chars?",
            author = "Jane", siteName = "Ex", contentHtml = "<p>Body text.</p>",
            note = "My overall thoughts.", tags = "ideas, deep work", addedAt = 1_700_000_000_000,
        )
        val hs = listOf(
            Highlight(id = 2, articleId = 7, text = "second bit", position = 50, note = "Why this matters"),
            Highlight(id = 1, articleId = 7, text = "first bit", position = 10),
        )
        val md = MarkdownBuilder.build(a, hs, "reading", includeFullText = true)
        assertTrue(md, md.startsWith("---\ntitle: \"A \\\"quoted\\\": title/with chars?\"\n"))
        assertTrue(md, md.contains("tags:\n  - \"reading\"\n  - \"ideas\"\n  - \"deep-work\"\n"))
        assertTrue(md, md.contains("## Notes\n\nMy overall thoughts."))
        assertTrue(md, md.indexOf("> first bit") < md.indexOf("> second bit"))
        // Highlight notes are footnotes: a numbered reference after the passage, the note at the bottom.
        assertTrue(md, md.contains("> first bit\n\n"))
        assertTrue(md, md.contains("> second bit[^1]\n"))
        assertTrue(md, md.contains("## Full text\n\nBody text."))
        assertTrue(md, md.trimEnd().endsWith("[^1]: Why this matters"))
        assertTrue(md, md.indexOf("[^1]: ") > md.indexOf("Body text."))
        assertFalse(md, md.contains("**Note:**"))
        assertEquals("A quoted title with chars.md", MarkdownBuilder.fileName(a))
    }

    @Test
    fun footnotesNumberInOrderAndKeepMultiLineNotes() {
        val a = Article(id = 1, url = "https://ex.com/p", title = "T", addedAt = 1_700_000_000_000)
        val hs = listOf(
            Highlight(id = 1, articleId = 1, text = "alpha line one\nalpha line two", position = 1, note = "First note"),
            Highlight(id = 2, articleId = 1, text = "beta", position = 2),
            Highlight(id = 3, articleId = 1, text = "gamma", position = 3, note = "Second note\n\nwith a second paragraph"),
        )
        val md = MarkdownBuilder.build(a, hs, "", includeFullText = false)
        assertTrue(md, md.contains("> alpha line one\n> alpha line two[^1]\n"))
        assertTrue(md, md.contains("> beta\n"))
        assertTrue(md, md.contains("> gamma[^2]\n"))
        assertTrue(md, md.contains("[^1]: First note\n[^2]: Second note\n\n    with a second paragraph\n"))
    }

    @Test
    fun localFilesExportTheirFileName() {
        val a = Article(id = 1, url = "local:abc123/Paper.pdf", title = "Paper", siteName = "PDF", addedAt = 1_700_000_000_000)
        val md = MarkdownBuilder.build(a, emptyList(), "", includeFullText = false)
        assertTrue(md, md.contains("source: \"Paper.pdf\""))
        assertTrue(md, md.contains("\nFile: Paper.pdf\n"))
    }

    @Test
    fun detectsPaywall() {
        val para = "This is a sentence of the real article body that should be kept by the extractor. "
        val html = """
            <html><head><title>Locked</title>
            <script type="application/ld+json">{"@type":"NewsArticle","isAccessibleForFree": "False"}</script></head>
            <body><article><h1>Locked</h1><p>${para.repeat(3)}</p></article></body></html>
        """.trimIndent()
        assertTrue(Extractor.fromHtml("https://news.example/locked", html.toByteArray(), "UTF-8").paywalled)
        val free = html.replace("isAccessibleForFree", "somethingElse")
        assertFalse(Extractor.fromHtml("https://news.example/free", free.toByteArray(), "UTF-8").paywalled)
        assertEquals("https://archive.ph/https://news.example/a?b=1", Paywall.archiveSearchUrl("https://news.example/a?b=1"))
    }
}

class FileTextTest {
    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, body) in entries) {
                z.putNextEntry(ZipEntry(name)); z.write(body.toByteArray()); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private val noPdf: (ByteArray) -> Extracted = { error("not a PDF") }

    @Test
    fun readsPlainText() {
        val text = "First paragraph is hard wrapped across several lines of text so\n" +
            "that it keeps going on the next line and the line after that one\nends here.\n\nShort\nlines\nstay"
        val r = FileText.read(PickedFile("notes.txt", "text/plain", text.toByteArray()), noPdf)
        assertEquals("notes", r.title)
        assertEquals("Text file", r.siteName)
        assertTrue(r.html, r.html.contains("<p>First paragraph is hard wrapped across several lines of text so that it keeps"))
        assertTrue(r.html, r.html.contains("<p>Short<br>lines<br>stay</p>"))
    }

    @Test
    fun readsMarkdown() {
        val md = "---\ntitle: \"Front title\"\nauthor: Ann\n---\n# Heading one\n\nSome **bold**, *em*, `co*de*` and [a link](https://x.example).\n\n" +
            "- one\n- two\n\n> quoted\n\n```\n<raw> & code\n```\n"
        val r = FileText.read(PickedFile("doc.md", null, md.toByteArray()), noPdf)
        assertEquals("Front title", r.title)
        assertEquals("Ann", r.author)
        assertTrue(r.html, r.html.contains("<h1>Heading one</h1>"))
        assertTrue(r.html, r.html.contains("<strong>bold</strong>, <em>em</em>, <code>co*de*</code> and <a href=\"https://x.example\">a link</a>."))
        assertTrue(r.html, r.html.contains("<ul><li>one</li><li>two</li></ul>"))
        assertTrue(r.html, r.html.contains("<blockquote><p>quoted</p></blockquote>"))
        assertTrue(r.html, r.html.contains("<pre><code>&lt;raw&gt; &amp; code</code></pre>"))
    }

    @Test
    fun readsDocx() {
        val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
        val doc = """<?xml version="1.0"?><w:document $w><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Intro</w:t></w:r></w:p>
            <w:p><w:r><w:t xml:space="preserve">Hello </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>world</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/></w:numPr></w:pPr><w:r><w:t>Item</w:t></w:r></w:p>
            </w:body></w:document>"""
        val core = """<cp:coreProperties xmlns:cp="x" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>My Doc</dc:title><dc:creator>Bo</dc:creator></cp:coreProperties>"""
        val bytes = zip("[Content_Types].xml" to "<Types/>", "word/document.xml" to doc, "docProps/core.xml" to core)
        assertEquals(FileKind.DOCX, FileText.kind("x.docx", null, bytes))
        val r = FileText.read(PickedFile("x.docx", null, bytes), noPdf)
        assertEquals("My Doc", r.title)
        assertEquals("Bo", r.author)
        assertTrue(r.html, r.html.contains("<h2>Intro</h2>"))
        assertTrue(r.html, r.html.contains("<p>Hello <strong>world</strong></p>"))
        assertTrue(r.html, r.html.contains("<ul><li>Item</li></ul>"))
    }

    @Test
    fun readsEpub() {
        val bytes = zip(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""",
            "OEBPS/content.opf" to """<package xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata><dc:title>Book</dc:title><dc:creator>Cy</dc:creator></metadata>
                <manifest><item id="c2" href="text/ch%202.xhtml"/><item id="c1" href="text/ch1.xhtml"/></manifest>
                <spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>""",
            "OEBPS/text/ch1.xhtml" to "<html><body><h1>One</h1><p>First chapter.</p><img src=\"../i.png\"></body></html>",
            "OEBPS/text/ch 2.xhtml" to "<html><body><h1>Two</h1><p>Second chapter.</p></body></html>",
        )
        val r = FileText.read(PickedFile("book.epub", "application/epub+zip", bytes), noPdf)
        assertEquals("Book", r.title)
        assertEquals("Cy", r.author)
        assertTrue(r.text, r.text.indexOf("First chapter") < r.text.indexOf("Second chapter"))
        assertFalse(r.html, r.html.contains("<img"))
    }

    @Test
    fun readsSavedHtmlPage() {
        val para = "This is a sentence of the real article body that should be kept by the extractor. "
        val html = """<html><head><title>Saved</title><link rel="canonical" href="https://news.example/story"></head>
            <body><nav>Menu</nav><article><h1>Saved</h1><p>${para.repeat(5)} <a href="/ref">ref</a></p></article></body></html>"""
        val r = FileText.read(PickedFile("Saved.html", "text/html", html.toByteArray()), noPdf)
        assertTrue(r.text.contains("real article body"))
        assertTrue(r.html, r.html.contains("https://news.example/ref"))
        assertFalse(r.paywalled)
    }

    @Test
    fun joinsPdfLines() {
        val html = FileText.pdfTextToHtml("A para-\ngraph that was\nwrapped.\n\n12\n\nNext one.")
        assertEquals("<p>A paragraph that was wrapped.</p><p>Next one.</p>", html)
    }

    @Test
    fun detectsKinds() {
        assertEquals(FileKind.PDF, FileText.kind("a.bin", null, "%PDF-1.7".toByteArray()))
        assertEquals(FileKind.HTML, FileText.kind("page", null, "<!DOCTYPE html><html><body>x</body></html>".toByteArray()))
        assertEquals(FileKind.MARKDOWN, FileText.kind("a.md", "application/octet-stream", "# x".toByteArray()))
        assertEquals(null, FileText.kind("a.png", "image/png", byteArrayOf(0x89.toByte(), 0x50, 0, 0, 1)))
    }
}
