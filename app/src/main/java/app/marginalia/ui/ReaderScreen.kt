package app.marginalia.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marginalia.App
import app.marginalia.data.Article
import app.marginalia.data.Highlight
import app.marginalia.data.STATE_ARCHIVED
import app.marginalia.data.STATE_FEED
import app.marginalia.data.STATE_SAVED
import app.marginalia.data.isLocalUrl
import app.marginalia.export.Exporter
import app.marginalia.files.Picker
import app.marginalia.net.Paywall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(id: Long, onBack: () -> Unit) {
    val app = App.instance
    val repo = app.repo
    val prefs = app.prefs
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()

    val article by remember(id) { repo.article(id) }.collectAsStateWithLifecycle(null)
    val highlights by remember(id) { repo.highlights(id) }.collectAsStateWithLifecycle(emptyList())

    var loading by remember { mutableStateOf(true) }
    var webView by remember { mutableStateOf<ReaderWebView?>(null) }
    var pageReady by remember { mutableStateOf(false) }
    var restored by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var editing by remember { mutableStateOf<Long?>(null) }
    var showNotes by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var textSize by remember { mutableIntStateOf(prefs.textSize) }
    var exporting by remember { mutableStateOf(false) }
    var exportDialog by remember { mutableStateOf<ExportDialog?>(null) }
    var pendingArchive by remember { mutableStateOf<Boolean?>(null) }
    var linkDialog by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        repo.markRead(id, true)
        try {
            repo.ensureContent(id)
        } catch (e: Exception) {
            // Shown from article.extractError.
        }
        loading = false
    }

    // ---- actions ----

    fun retry() {
        scope.launch {
            loading = true
            try {
                repo.extractInto(id)
            } catch (e: Exception) {
                ctx.toast("Couldn't download the article: ${e.message}")
            }
            loading = false
        }
    }

    suspend fun exportNow(archive: Boolean) {
        val toDrive = prefs.exportToDrive
        exporting = true
        if (toDrive) exportDialog = ExportDialog.Sending // a phone folder is written too fast to need it
        val result = Exporter.export(ctx, id)
        exporting = false
        val name = result.getOrElse {
            exportDialog = if (it is Exporter.QueuedException) {
                // Queued: it goes to Drive by itself later, so finishing the article can go ahead.
                if (archive) repo.setState(id, STATE_ARCHIVED)
                ExportDialog.Queued(archive)
            } else {
                ExportDialog.Failed(it.message ?: "Something went wrong.", archive)
            }
            return
        }
        if (archive) repo.setState(id, STATE_ARCHIVED)
        exportDialog = ExportDialog.Done(name, toDrive, archive)
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val archive = pendingArchive
        pendingArchive = null
        if (uri != null) {
            Exporter.rememberFolder(ctx, uri)
            if (archive != null) scope.launch { exportNow(archive) }
        }
    }

    fun export(archive: Boolean) {
        if (exporting) return
        if (prefs.exportToDrive && prefs.inboxAddress == null) {
            ctx.toast("Notes go to Google Drive through the desktop inbox. Set it up in Settings first.")
        } else if (!Exporter.ready()) {
            pendingArchive = archive
            ctx.toast("Choose the folder your Obsidian notes should go to")
            pickFolder.launch(null)
        } else {
            scope.launch { exportNow(archive) }
        }
    }

    /** Finishes an article that isn't worth a note: archived as a record, never exported. */
    fun archiveWithoutExport() {
        if (exporting) return
        app.appScope.launch { repo.archiveWithoutExport(id) }
        ctx.toast("Archived without exporting")
        onBack()
    }

    fun shareMarkdown() {
        scope.launch {
            try {
                val uri = Exporter.shareableFile(ctx, id)
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(Intent.createChooser(send, "Share note"))
            } catch (e: Exception) {
                ctx.toast("Couldn't share: ${e.message}")
            }
        }
    }

    fun searchArchive() {
        article?.let { openUrl(ctx, Paywall.archiveSearchUrl(it.url)) }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                loading = true
                try {
                    val file = withContext(Dispatchers.IO) { Picker.read(ctx, uri) }
                    repo.loadFromFile(id, file)
                    ctx.toast("Loaded the text from ${file.name}")
                } catch (e: Exception) {
                    ctx.toast("Couldn't read the file: ${e.message}")
                }
                loading = false
            }
        }
    }

    fun loadFile() = pickFile.launch(Picker.MIME_TYPES)

    fun setSize(size: Int) {
        textSize = size.coerceIn(12, 30)
        prefs.textSize = textSize
        webView?.evaluateJavascript("Marg.setFontSize($textSize)", null)
    }

    fun capture(wv: WebView, withNote: Boolean, done: () -> Unit) {
        wv.evaluateJavascript("Marg.capture()") { res ->
            done()
            if (res.isNullOrBlank() || res == "null") return@evaluateJavascript
            val o = runCatching { JSONObject(res) }.getOrNull() ?: return@evaluateJavascript
            scope.launch {
                val hid = repo.addHighlight(
                    Highlight(
                        articleId = id,
                        text = o.optString("text"),
                        prefix = o.optString("prefix"),
                        suffix = o.optString("suffix"),
                        position = o.optInt("position"),
                    )
                )
                if (withNote) editing = hid
            }
        }
    }

    // ---- page loading ----

    val content = article?.contentHtml
    LaunchedEffect(webView, content, dark) {
        val wv = webView ?: return@LaunchedEffect
        val a = article ?: return@LaunchedEffect
        if (content == null) return@LaunchedEffect
        pageReady = false
        val baseUrl = if (isLocalUrl(a.url)) null else a.url
        wv.loadDataWithBaseURL(baseUrl, ReaderHtml.build(ctx, a, dark, textSize), "text/html", "utf-8", null)
    }

    LaunchedEffect(pageReady, highlights) {
        val wv = webView ?: return@LaunchedEffect
        if (!pageReady) return@LaunchedEffect
        wv.evaluateJavascript("Marg.applyHighlights(${ReaderHtml.highlightsJson(highlights)})", null)
        if (!restored) {
            restored = true
            val p = article?.scrollProgress ?: 0f
            if (p > 0.02f && p < 0.98f) {
                delay(150)
                wv.evaluateJavascript("Marg.scrollToRatio($p)", null)
            }
        }
    }

    // ---- layout ----

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(article?.siteName.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    val a = article
                    if (a != null) {
                        when (a.state) {
                            STATE_FEED -> IconButton(onClick = {
                                app.appScope.launch { repo.saveFromFeed(id) }
                                ctx.toast("Saved to Library")
                            }) { Icon(Icons.Outlined.BookmarkBorder, "Save to Library") }
                            STATE_SAVED -> IconButton(onClick = {
                                scope.launch { repo.setState(id, STATE_ARCHIVED) }
                                ctx.toast("Archived")
                            }) { Icon(Icons.Filled.Archive, "Archive") }
                            else -> IconButton(onClick = {
                                scope.launch { repo.setState(id, STATE_SAVED) }
                                ctx.toast("Moved back to Library")
                            }) { Icon(Icons.Filled.Unarchive, "Move to Library") }
                        }
                        StarButton(a.starred) {
                            val star = !a.starred
                            app.appScope.launch { repo.setStarred(id, star) }
                            if (star && a.state == STATE_FEED) ctx.toast("Starred and saved to Library")
                        }
                        IconButton(onClick = { showNotes = true }) {
                            BadgedBox(badge = {
                                if (highlights.isNotEmpty()) Badge { Text("${highlights.size}") }
                            }) { Icon(Icons.Filled.EditNote, "Notes and highlights") }
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                val close = { menuOpen = false }
                                MenuEntry("Finish: export to Obsidian and archive") { close(); export(true) }
                                if (a.state != STATE_ARCHIVED) {
                                    MenuEntry("Finish: archive without exporting") { close(); archiveWithoutExport() }
                                }
                                MenuEntry("Export to Obsidian (keep in Library)") { close(); export(false) }
                                MenuEntry("Share note as Markdown") { close(); shareMarkdown() }
                                HorizontalDivider()
                                MenuEntry("Larger text") { close(); setSize(textSize + 1) }
                                MenuEntry("Smaller text") { close(); setSize(textSize - 1) }
                                HorizontalDivider()
                                if (!isLocalUrl(a.url)) {
                                    MenuEntry("Download article again") { close(); retry() }
                                    MenuEntry("Search archive.ph (paywall)") { close(); searchArchive() }
                                    MenuEntry("Load text from a link…") { close(); linkDialog = true }
                                }
                                MenuEntry("Load text from a file…") { close(); loadFile() }
                                HorizontalDivider()
                                if (!isLocalUrl(a.url)) {
                                    MenuEntry("Open in browser") { close(); openUrl(ctx, a.url) }
                                    MenuEntry("Share link") { close(); shareText(ctx, a.title, a.url) }
                                }
                                MenuEntry("Delete") { close(); confirmDelete = true }
                            }
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            val a = article
            if (a != null && a.contentHtml != null && a.state != STATE_ARCHIVED && progress >= 0.9f) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!exporting) {
                        ExtendedFloatingActionButton(
                            onClick = { archiveWithoutExport() },
                            icon = { Icon(Icons.Filled.Archive, null) },
                            text = { Text("Archive, don't export") },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    ExtendedFloatingActionButton(
                        onClick = { export(true) },
                        icon = { Icon(Icons.Filled.Done, null) },
                        text = { Text(if (exporting) "Exporting…" else "Finish & export") },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val a = article
            when {
                a == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                a.contentHtml == null && loading -> Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text("Fetching the article…", Modifier.padding(top = 16.dp))
                }
                a.contentHtml == null -> ExtractFailed(
                    a,
                    onRetry = { retry() },
                    onOpen = { openUrl(ctx, a.url) },
                    onArchive = { searchArchive() },
                    onLink = { linkDialog = true },
                    onFile = { loadFile() },
                )
                else -> Column(Modifier.fillMaxSize()) {
                if (a.paywalled) {
                    PaywallBanner(
                        onArchive = { searchArchive() },
                        onLink = { linkDialog = true },
                        onFile = { loadFile() },
                        onDismiss = { scope.launch { repo.setPaywalled(id, false) } },
                    )
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { c ->
                        ReaderWebView(c).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            setBackgroundColor(if (dark) 0xFF161514.toInt() else 0xFFFBFAF7.toInt())
                            addJavascriptInterface(
                                ReaderBridge(
                                    onReady = { pageReady = true },
                                    onHighlightTap = { editing = it },
                                    onProgress = { p ->
                                        progress = p
                                        app.appScope.launch { repo.setProgress(id, p) }
                                    },
                                ),
                                "Android",
                            )
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val u = request.url
                                    val base = article?.url
                                    // In-page anchors (footnotes) stay in the reader.
                                    if (u.fragment != null && u.buildUpon().fragment(null).build().toString() == base) return false
                                    if (u.scheme == "about" || u.scheme == "data") return false
                                    openUrl(c, u.toString())
                                    return true
                                }
                            }
                            onSelectionAction = { kind, done -> capture(this, kind == "note", done) }
                            webView = this
                        }
                    },
                    onRelease = { it.destroy() },
                )
                }
            }
            if (loading && a?.contentHtml != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
        }
    }

    // ---- sheets and dialogs ----

    if (showNotes) {
        article?.let { a ->
            ModalBottomSheet(
                onDismissRequest = { showNotes = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                NotesSheet(
                    a = a,
                    highlights = highlights,
                    onJump = { hid ->
                        showNotes = false
                        webView?.evaluateJavascript("Marg.scrollToHighlight($hid)", null)
                    },
                    onEdit = { editing = it },
                )
            }
        }
    }

    editing?.let { hid ->
        highlights.find { it.id == hid }?.let { h ->
            HighlightDialog(
                h = h,
                onDismiss = { editing = null },
                onSave = { note, color ->
                    app.appScope.launch { repo.updateHighlight(h.copy(note = note, color = color)) }
                    editing = null
                },
                onDelete = {
                    app.appScope.launch { repo.deleteHighlight(h.id) }
                    editing = null
                },
            )
        }
    }

    if (linkDialog) {
        UrlDialog(
            title = "Load text from a link",
            label = "Address of a copy (archive.ph, etc.)",
            confirm = "Load",
            onDismiss = { linkDialog = false },
        ) { link ->
            repo.loadFromLink(id, link)
            linkDialog = false
            ctx.toast("Loaded the text. Your highlights and notes are kept.")
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete article?",
            body = "This removes the article and its highlights and notes from the app. Notes already exported to Obsidian stay there.",
            confirm = "Delete",
            onConfirm = {
                app.appScope.launch { repo.delete(id) }
                onBack()
            },
            onDismiss = { confirmDelete = false },
        )
    }

    exportDialog?.let { d ->
        ExportResultDialog(
            d,
            onClose = {
                exportDialog = null
                // A finished article was archived: leave the reader once you've seen the result.
                if ((d is ExportDialog.Done && d.archived) || (d is ExportDialog.Queued && d.archived)) onBack()
            },
            onRetry = { archive -> exportDialog = null; export(archive) },
        )
    }
}

/** What the export dialog shows: sending, then the outcome. */
private sealed class ExportDialog {
    object Sending : ExportDialog()
    data class Done(val name: String, val toDrive: Boolean, val archived: Boolean) : ExportDialog()
    data class Queued(val archived: Boolean) : ExportDialog()
    data class Failed(val message: String, val archive: Boolean) : ExportDialog()
}

@Composable
private fun ExportResultDialog(d: ExportDialog, onClose: () -> Unit, onRetry: (archive: Boolean) -> Unit) {
    val archivedNote = " The article is now in your Archive."
    when (d) {
        ExportDialog.Sending -> AlertDialog(
            onDismissRequest = {}, // wait for the answer
            confirmButton = {},
            title = { Text("Sending to Google Drive") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(16.dp))
                    Text("Saving the note to your notes folder…")
                }
            },
        )
        is ExportDialog.Done -> AlertDialog(
            onDismissRequest = onClose,
            confirmButton = { TextButton(onClick = onClose) { Text("OK") } },
            icon = { Icon(Icons.Filled.Done, null) },
            title = { Text(if (d.toDrive) "Saved to Google Drive" else "Exported") },
            text = {
                val where = if (d.toDrive) {
                    "\"${d.name}\" is in your Drive notes folder. It appears in your vault once Drive for desktop syncs."
                } else {
                    "\"${d.name}\" is in your export folder."
                }
                Text(where + (if (d.archived) archivedNote else ""))
            },
        )
        is ExportDialog.Queued -> AlertDialog(
            onDismissRequest = onClose,
            confirmButton = { TextButton(onClick = onClose) { Text("OK") } },
            title = { Text("Not sent yet") },
            text = {
                Text(
                    "There's no connection right now. The note will be sent to Google Drive automatically when you're " +
                        "online." + (if (d.archived) archivedNote else "")
                )
            },
        )
        is ExportDialog.Failed -> AlertDialog(
            onDismissRequest = onClose,
            confirmButton = { TextButton(onClick = { onRetry(d.archive) }) { Text("Try again") } },
            dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
            title = { Text("Export failed") },
            text = { Text(d.message) },
        )
    }
}

@Composable
private fun MenuEntry(label: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, onClick = onClick)
}

@Composable
private fun ExtractFailed(
    a: Article,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
    onArchive: () -> Unit,
    onLink: () -> Unit,
    onFile: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(a.title, style = MaterialTheme.typography.titleLarge)
        Text("Couldn't get the article text.", style = MaterialTheme.typography.bodyLarge)
        a.extractError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        a.summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Text(
            "Some sites build their pages with scripts or block apps. You can still keep notes on this article and export them.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onRetry) { Text("Try again") }
            OutlinedButton(onClick = onOpen) { Text("Open in browser") }
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Text("Behind a paywall?", style = MaterialTheme.typography.titleMedium)
        Text(
            "archive.ph may have a saved copy. Search it, then copy the link of a copy and load it here, " +
                "or save the page as a PDF in your browser (Share > Print > Save as PDF) and load that file.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(onClick = onArchive) { Text("Search archive.ph") }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onLink) { Text("Load from link") }
            OutlinedButton(onClick = onFile) { Text("Load from file") }
        }
    }
}

@Composable
private fun PaywallBanner(onArchive: () -> Unit, onLink: () -> Unit, onFile: () -> Unit, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text("This page looks subscriber-only", style = MaterialTheme.typography.titleSmall)
            Text(
                "If the text stops early, archive.ph may have the full article.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onArchive) { Text("Search archive.ph") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Hide") }
                TextButton(onClick = onLink) { Text("Load link") }
                TextButton(onClick = onFile) { Text("Load file") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotesSheet(a: Article, highlights: List<Highlight>, onJump: (Long) -> Unit, onEdit: (Long) -> Unit) {
    val app = App.instance
    val repo = app.repo
    var note by remember(a.id) { mutableStateOf(a.note) }
    var tags by remember(a.id) { mutableStateOf(a.tags) }
    val latestNote by rememberUpdatedState(note)
    val latestTags by rememberUpdatedState(tags)

    LaunchedEffect(note, tags) {
        delay(500)
        repo.setNote(a.id, note)
        repo.setTags(a.id, tags)
    }
    DisposableEffect(a.id) {
        onDispose {
            app.appScope.launch {
                repo.setNote(a.id, latestNote)
                repo.setTags(a.id, latestTags)
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxWidth().imePadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("Notes", style = MaterialTheme.typography.titleMedium) }
        item {
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Your thoughts on this article") },
                minLines = 4,
            )
        }
        item {
            OutlinedTextField(
                value = tags,
                onValueChange = { tags = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Tags (comma separated)") },
                singleLine = true,
            )
        }
        item {
            Spacer(Modifier.height(4.dp))
            Text("Highlights (${highlights.size})", style = MaterialTheme.typography.titleMedium)
            if (highlights.isEmpty()) {
                Text(
                    "Select text in the article, then tap Highlight or Note in the menu that appears.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        items(highlights, key = { it.id }) { h ->
            val color = HIGHLIGHT_COLORS.firstOrNull { it.first == h.color }?.second ?: HIGHLIGHT_COLORS[0].second
            Card(onClick = { onJump(h.id) }, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.height(IntrinsicSize.Min).padding(12.dp)) {
                    Box(Modifier.width(4.dp).fillMaxHeight().background(color))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(h.text, maxLines = 8, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        if (h.note.isNotBlank()) {
                            Text(
                                h.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                    IconButton(onClick = { onEdit(h.id) }) { Icon(Icons.Filled.Edit, "Edit highlight") }
                }
            }
        }
    }
}

@Composable
private fun HighlightDialog(h: Highlight, onDismiss: () -> Unit, onSave: (String, String) -> Unit, onDelete: () -> Unit) {
    var note by remember(h.id) { mutableStateOf(h.note) }
    var color by remember(h.id) { mutableStateOf(h.color) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Highlight") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("“${h.text}”", fontStyle = FontStyle.Italic, maxLines = 8, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    HIGHLIGHT_COLORS.forEach { (name, c) ->
                        val ring = if (color == name) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier
                        Box(Modifier.size(32.dp).clip(CircleShape).background(c).then(ring).clickable { color = name })
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Note") },
                    minLines = 3,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(note, color) }) { Text("Save") } },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
