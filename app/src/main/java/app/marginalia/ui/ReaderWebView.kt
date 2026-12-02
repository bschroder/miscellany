package app.marginalia.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import app.marginalia.data.Article
import app.marginalia.data.Highlight
import app.marginalia.data.readingTime
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/**
 * WebView that adds "Highlight" and "Note" to the text-selection menu
 * (next to Copy / Share / Select all).
 */
@SuppressLint("ViewConstructor")
class ReaderWebView(context: Context) : WebView(context) {
    /** Called with "highlight" or "note" and a callback that closes the selection menu. */
    var onSelectionAction: ((kind: String, done: () -> Unit) -> Unit)? = null

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? =
        super.startActionMode(callback?.let { wrap(it) }, type)

    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? =
        super.startActionMode(callback?.let { wrap(it) })

    private fun wrap(cb: ActionMode.Callback): ActionMode.Callback = object : ActionMode.Callback2() {
        private fun addItems(menu: Menu) {
            if (menu.findItem(ID_HIGHLIGHT) == null) menu.add(Menu.NONE, ID_HIGHLIGHT, 0, "Highlight")
            if (menu.findItem(ID_NOTE) == null) menu.add(Menu.NONE, ID_NOTE, 1, "Note")
        }

        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            val result = cb.onCreateActionMode(mode, menu)
            addItems(menu)
            return result
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            cb.onPrepareActionMode(mode, menu)
            addItems(menu)
            return true
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            val kind = when (item.itemId) {
                ID_HIGHLIGHT -> "highlight"
                ID_NOTE -> "note"
                else -> return cb.onActionItemClicked(mode, item)
            }
            val handler = onSelectionAction
            if (handler == null) mode.finish() else handler(kind) { mode.finish() }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) = cb.onDestroyActionMode(mode)

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            if (cb is ActionMode.Callback2) cb.onGetContentRect(mode, view, outRect)
            else super.onGetContentRect(mode, view, outRect)
        }
    }

    companion object {
        private const val ID_HIGHLIGHT = 0x4d4101
        private const val ID_NOTE = 0x4d4102
    }
}

/** Calls from reader.js. They arrive on a background thread, so hop to the main thread. */
class ReaderBridge(
    private val onReady: () -> Unit,
    private val onHighlightTap: (Long) -> Unit,
    private val onProgress: (Float) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun ready() {
        main.post(onReady)
    }

    @JavascriptInterface
    fun highlightTapped(id: String) {
        id.toLongOrNull()?.let { main.post { onHighlightTap(it) } }
    }

    @JavascriptInterface
    fun progress(value: String) {
        value.toFloatOrNull()?.let { main.post { onProgress(it) } }
    }
}

object ReaderHtml {
    private var css: String? = null
    private var js: String? = null

    private fun asset(ctx: Context, name: String) = ctx.assets.open(name).bufferedReader().use { it.readText() }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun build(ctx: Context, a: Article, dark: Boolean, fontSize: Int): String {
        val style = css ?: asset(ctx, "reader.css").also { css = it }
        val script = js ?: asset(ctx, "reader.js").also { js = it }
        val meta = listOfNotNull(
            a.siteName,
            a.author,
            a.publishedAt?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) },
            readingTime(a.wordCount),
        ).joinToString(" · ")
        return buildString {
            append("<!doctype html><html><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            append("<style>").append(style).append("</style>")
            append("<style>:root{--fs:").append(fontSize).append("px}</style>")
            append("</head><body class=\"").append(if (dark) "dark" else "light").append("\">")
            append("<div id=\"root\"><header><h1 class=\"title\">").append(esc(a.title)).append("</h1>")
            append("<div class=\"meta\">").append(esc(meta)).append("</div></header>")
            append("<article>").append(a.contentHtml.orEmpty()).append("</article></div>")
            append("<script>").append(script).append("</script>")
            append("</body></html>")
        }
    }

    fun highlightsJson(hs: List<Highlight>): String = JSONArray().apply {
        hs.forEach { h ->
            put(
                JSONObject()
                    .put("id", h.id)
                    .put("text", h.text)
                    .put("prefix", h.prefix)
                    .put("suffix", h.suffix)
                    .put("position", h.position)
                    .put("color", h.color)
                    .put("hasNote", h.note.isNotBlank())
            )
        }
    }.toString()
}
