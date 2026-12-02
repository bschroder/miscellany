package app.marginalia.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/**
 * The desktop inbox: a small Google Apps Script web app (`inbox/Code.gs`) that a bookmarklet in desktop Chrome adds
 * links to. The app lists the waiting links, saves them, then tells the inbox to drop them.
 */
object Inbox {
    data class Item(val id: String, val url: String)

    /** The inbox answered, but with a problem (as opposed to not being reachable at all). */
    class InboxException(message: String) : IOException(message)

    private const val HEADER = "miscellany-inbox"
    private const val UPDATE_HINT =
        "Update the inbox script (Code.gs) and deploy a new version, as described under \"Obsidian notes via Google " +
            "Drive\" in the app's README."

    /** The inbox address (".../exec?key=...") found in a piece of text, without any other parameters, or null. */
    fun addressFrom(text: String): String? {
        val url = Urls.findIn(text)?.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || url.host != "script.google.com") return null
        if (!url.encodedPath.contains("/macros/") || !url.encodedPath.endsWith("/exec")) return null
        val key = url.queryParameter("key")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return url.newBuilder().query(null).fragment(null).addQueryParameter("key", key).build().toString()
    }

    /**
     * For a script.google.com link that isn't an inbox address, what's wrong with it (to show instead of saving a
     * Google sign-in page as an article). Null for any other link.
     */
    fun scriptLinkProblem(link: String): String? {
        val url = link.toHttpUrlOrNull() ?: return null
        if (url.host != "script.google.com") return null
        val path = url.encodedPath
        return when {
            path.endsWith("/dev") ->
                "That's the script's test address (ending in /dev), which needs a Google sign-in. Use the Web app " +
                    "address from Deploy > Manage deployments (it ends in /exec), opened with its ?key=…"
            path.endsWith("/exec") ->
                "That inbox address has no key. Open the setup page (the address ending in ?key=…) and share that."
            else ->
                "That's the Apps Script editor, not the inbox. Open the inbox setup page (the address ending in " +
                    "/exec?key=…) and share that."
        }
    }

    fun listUrl(address: String): String = withAction(address, "list")

    fun ackUrl(address: String, ids: List<String>): String = withAction(address, "ack", "ids" to ids.joinToString(","))

    /** Where to POST a note (the body is the note, base64 encoded). */
    fun noteUrl(address: String, fileName: String): String = withAction(address, "note", "name" to fileName)

    /** Asks which Drive folder notes are saved to. */
    fun folderUrl(address: String): String = withAction(address, "folder")

    private fun withAction(address: String, action: String, vararg params: Pair<String, String>): String {
        val b = (address.toHttpUrlOrNull() ?: throw IOException("The inbox address isn't a web address."))
            .newBuilder()
            .setQueryParameter("action", action)
        for ((k, v) in params) b.setQueryParameter(k, v)
        return b.build().toString()
    }

    /** The body for [noteUrl]: base64 keeps the note's characters intact on the way into Apps Script. */
    fun noteBody(markdown: String): String =
        java.util.Base64.getEncoder().encodeToString(markdown.toByteArray(Charsets.UTF_8))

    /**
     * Reads the inbox's reply: a header line, then one "id<TAB>link" line per waiting link.
     * Throws if the reply isn't from an inbox (a Google sign-in page, say) or reports an error.
     */
    fun parse(reply: String): List<Item> {
        val lines = checked(
            reply,
            "That address didn't answer like a Miscellany inbox. Check that the script is deployed as a web app " +
                "with access for \"Anyone\", and that the address is complete.",
        )
        return lines.drop(1).mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@mapNotNull null
            val url = line.substring(tab + 1).trim()
            if (url.isEmpty()) null else Item(line.substring(0, tab), url)
        }
    }

    /** Reads the reply to [noteUrl] and returns the saved file's name. */
    fun parseSaved(reply: String): String {
        val lines = checked(reply, "The inbox didn't take the note. $UPDATE_HINT")
        return lines.firstOrNull { it.startsWith("ok saved ") }?.removePrefix("ok saved ")?.trim()
            ?: throw InboxException("The inbox didn't confirm the note was saved. $UPDATE_HINT")
    }

    /** Reads the reply to [folderUrl] and returns the folder's name. */
    fun parseFolder(reply: String): String {
        val lines = checked(reply, "The inbox didn't answer the question. $UPDATE_HINT")
        return lines.firstOrNull { it.startsWith("ok folder ") }?.removePrefix("ok folder ")?.trim()
            ?: throw InboxException("The inbox doesn't know about a notes folder yet. $UPDATE_HINT")
    }

    /** The reply's non-empty lines, after checking it comes from an inbox and reports no error. */
    private fun checked(reply: String, notAnInbox: String): List<String> {
        val lines = reply.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.firstOrNull()?.startsWith(HEADER) != true) throw InboxException(notAnInbox)
        lines.firstOrNull { it.startsWith("error") }?.let {
            throw InboxException("The inbox says: ${it.removePrefix("error").trim()}.")
        }
        return lines
    }
}
