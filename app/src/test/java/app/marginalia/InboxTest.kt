package app.marginalia

import app.marginalia.net.Inbox
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxTest {
    private val address = "https://script.google.com/macros/s/AKfycbx123/exec?key=abc123"

    @Test
    fun findsAddressInSharedText() {
        assertEquals(address, Inbox.addressFrom("Miscellany inbox setup $address"))
        // Other parameters (an add link, say) are dropped; only the key is kept.
        assertEquals(address, Inbox.addressFrom("$address&action=add&url=https%3A%2F%2Fexample.com"))
        assertEquals(
            "https://script.google.com/a/macros/example.org/s/X/exec?key=k",
            Inbox.addressFrom("https://script.google.com/a/macros/example.org/s/X/exec?key=k"),
        )
    }

    @Test
    fun ignoresOtherLinks() {
        assertNull(Inbox.addressFrom("https://example.com/article?key=abc"))
        assertNull(Inbox.addressFrom("https://script.google.com/macros/s/AKfycbx123/exec"))
        assertNull(Inbox.addressFrom("https://script.google.com/macros/s/AKfycbx123/dev?key=abc"))
        assertNull(Inbox.addressFrom("http://script.google.com/macros/s/AKfycbx123/exec?key=abc"))
        assertNull(Inbox.addressFrom("no link here"))
    }

    @Test
    fun explainsWrongScriptLinks() {
        assertTrue(Inbox.scriptLinkProblem("https://script.google.com/macros/s/X/dev")!!.contains("/dev"))
        assertTrue(Inbox.scriptLinkProblem("https://script.google.com/macros/s/X/exec")!!.contains("no key"))
        assertTrue(Inbox.scriptLinkProblem("https://script.google.com/home/projects/X/edit")!!.contains("editor"))
        assertNull(Inbox.scriptLinkProblem("https://example.com/article"))
    }

    @Test
    fun buildsActionUrls() {
        assertEquals("$address&action=list", Inbox.listUrl(address))
        assertEquals("$address&action=ack&ids=1-2%2C3-4", Inbox.ackUrl(address, listOf("1-2", "3-4")))
    }

    @Test
    fun parsesReply() {
        val reply = "miscellany-inbox 1\n1732700000000-42\thttps://example.com/a?x=1&y=2\n\n1732700000001-7\thttps://example.org/b\n"
        val items = Inbox.parse(reply)
        assertEquals(2, items.size)
        assertEquals(Inbox.Item("1732700000000-42", "https://example.com/a?x=1&y=2"), items[0])
        assertEquals("https://example.org/b", items[1].url)
        assertTrue(Inbox.parse("miscellany-inbox 1\n").isEmpty())
        assertTrue(Inbox.parse("miscellany-inbox 1\nok removed 2\n").isEmpty())
    }

    @Test
    fun buildsNoteRequest() {
        assertEquals("$address&action=note&name=A%20title%20%26%20more.md", Inbox.noteUrl(address, "A title & more.md"))
        assertEquals("$address&action=folder", Inbox.folderUrl(address))
        val md = "---\ntitle: \"Über – “quotes”\"\n---\n"
        assertEquals(md, String(java.util.Base64.getDecoder().decode(Inbox.noteBody(md)), Charsets.UTF_8))
    }

    @Test
    fun parsesNoteReplies() {
        assertEquals("A title.md", Inbox.parseSaved("miscellany-inbox 2\nok saved A title.md\n"))
        assertEquals("notes_articles", Inbox.parseFolder("miscellany-inbox 2\nok folder notes_articles\n"))
        val e = assertThrows(Inbox.InboxException::class.java) {
            Inbox.parseSaved("miscellany-inbox 2\nerror no notes folder is set up\n")
        }
        assertEquals("The inbox says: no notes folder is set up.", e.message)
        // An inbox script from before notes existed answers a POST with an Apps Script error page.
        val old = assertThrows(Inbox.InboxException::class.java) {
            Inbox.parseSaved("<!doctype html><html>Script function not found: doPost</html>")
        }
        assertTrue(old.message!!.contains("Update the inbox script"))
        assertThrows(Inbox.InboxException::class.java) { Inbox.parseFolder("miscellany-inbox 1\n") }
    }

    @Test
    fun rejectsOtherReplies() {
        assertThrows(IOException::class.java) { Inbox.parse("<!doctype html><html>Sign in</html>") }
        val e = assertThrows(IOException::class.java) {
            Inbox.parse("miscellany-inbox 1\nerror the key in this inbox address is wrong\n")
        }
        assertEquals("The inbox says: the key in this inbox address is wrong.", e.message)
    }
}
