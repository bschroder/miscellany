package app.marginalia.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/**
 * The desktop inbox: a small Google Apps Script web app (`inbox/Code.gs`) that a bookmarklet in desktop Chrome adds
 * links to. The app lists the waiting links, saves them, then tells the inbox to drop them.
 */
object Inbox {
    data class Item(val id: String, val url: String)

    private const val HEADER = "miscellany-inbox"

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

    fun listUrl(address: String): String = withAction(address, "list", null)

    fun ackUrl(address: String, ids: List<String>): String = withAction(address, "ack", ids.joinToString(","))

    private fun withAction(address: String, action: String, ids: String?): String {
        val b = (address.toHttpUrlOrNull() ?: throw IOException("The inbox address isn't a web address."))
            .newBuilder()
            .setQueryParameter("action", action)
        if (ids != null) b.setQueryParameter("ids", ids)
        return b.build().toString()
    }

    /**
     * Reads the inbox's reply: a header line, then one "id<TAB>link" line per waiting link.
     * Throws if the reply isn't from an inbox (a Google sign-in page, say) or reports an error.
     */
    fun parse(reply: String): List<Item> {
        val lines = reply.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.firstOrNull()?.startsWith(HEADER) != true) {
            throw IOException(
                "That address didn't answer like a Miscellany inbox. Check that the script is deployed as a web app " +
                    "with access for \"Anyone\", and that the address is complete."
            )
        }
        lines.firstOrNull { it.startsWith("error") }?.let {
            throw IOException("The inbox says: ${it.removePrefix("error").trim()}.")
        }
        return lines.drop(1).mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@mapNotNull null
            val url = line.substring(tab + 1).trim()
            if (url.isEmpty()) null else Item(line.substring(0, tab), url)
        }
    }
}
