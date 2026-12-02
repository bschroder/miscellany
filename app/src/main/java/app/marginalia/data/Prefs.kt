package app.marginalia.data

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** SAF tree URI of the folder Markdown notes are written to. */
    var exportTreeUri: String?
        get() = sp.getString("export_uri", null)
        set(v) = sp.edit().putString("export_uri", v).apply()

    var includeFullText: Boolean
        get() = sp.getBoolean("full_text", true)
        set(v) = sp.edit().putBoolean("full_text", v).apply()

    var archiveOnFinish: Boolean
        get() = sp.getBoolean("archive_on_finish", true)
        set(v) = sp.edit().putBoolean("archive_on_finish", v).apply()

    /** Comma-separated tags added to every exported note. */
    var defaultTags: String
        get() = sp.getString("default_tags", "reading") ?: "reading"
        set(v) = sp.edit().putString("default_tags", v).apply()

    var textSize: Int
        get() = sp.getInt("text_size", 18)
        set(v) = sp.edit().putInt("text_size", v).apply()

    var backgroundRefresh: Boolean
        get() = sp.getBoolean("bg_refresh", true)
        set(v) = sp.edit().putBoolean("bg_refresh", v).apply()

    /** Address of the desktop inbox web app (".../exec?key=..."), or null when none is set up. */
    var inboxAddress: String?
        get() = sp.getString("inbox_address", null)?.takeIf { it.isNotBlank() }
        set(v) = sp.edit().putString("inbox_address", v?.trim()?.takeIf { it.isNotEmpty() }).apply()

    /** Send exported notes to Google Drive through the desktop inbox instead of writing them to a phone folder. */
    var exportToDrive: Boolean
        get() = sp.getBoolean("export_to_drive", false)
        set(v) = sp.edit().putBoolean("export_to_drive", v).apply()

    /** Articles whose note couldn't be sent to Drive yet (no connection), oldest id first. */
    val queuedDriveExports: List<Long>
        get() = (sp.getStringSet("drive_queue", null) ?: emptySet()).mapNotNull { it.toLongOrNull() }.sorted()

    fun queueDriveExport(id: Long) = editQueue { it += id.toString() }

    fun unqueueDriveExport(id: Long) = editQueue { it -= id.toString() }

    @Synchronized
    private fun editQueue(change: (MutableSet<String>) -> Unit) {
        val set = HashSet(sp.getStringSet("drive_queue", null) ?: emptySet())
        change(set)
        sp.edit().putStringSet("drive_queue", set).apply()
    }
}
