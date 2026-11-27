package app.marginalia.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.marginalia.App
import app.marginalia.export.Exporter
import app.marginalia.net.Inbox
import app.marginalia.work.RefreshWorker
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val prefs = App.instance.prefs
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var folder by remember { mutableStateOf(Exporter.folderName(ctx)) }
    var fullText by remember { mutableStateOf(prefs.includeFullText) }
    var archiveOnFinish by remember { mutableStateOf(prefs.archiveOnFinish) }
    var tags by remember { mutableStateOf(prefs.defaultTags) }
    var textSize by remember { mutableIntStateOf(prefs.textSize) }
    var bgRefresh by remember { mutableStateOf(prefs.backgroundRefresh) }
    var exportingAll by remember { mutableStateOf(false) }
    var inbox by remember { mutableStateOf(prefs.inboxAddress.orEmpty()) }
    var checkingInbox by remember { mutableStateOf(false) }
    var inboxResult by remember { mutableStateOf<String?>(null) }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            Exporter.rememberFolder(ctx, uri)
            folder = Exporter.folderName(ctx)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Obsidian export", style = MaterialTheme.typography.titleMedium)
            Text(
                "Each finished article becomes one Markdown note (title, source, tags, your notes, highlights, and optionally the full text). " +
                    "Pick a folder on this phone. To get the notes into your vault on the PC, sync that folder (for example with Syncthing or " +
                    "FolderSync), or use \"Share note as Markdown\" in the reader to send a note to Google Drive.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Folder: ${folder ?: "not chosen yet"}", style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { pickFolder.launch(null) }) { Text(if (folder == null) "Choose folder" else "Change folder") }
                OutlinedButton(
                    enabled = folder != null && !exportingAll,
                    onClick = {
                        exportingAll = true
                        scope.launch {
                            val (ok, total) = Exporter.exportPending(ctx)
                            exportingAll = false
                            ctx.toast(if (total == 0) "Everything in the Archive is already exported" else "Exported $ok of $total")
                        }
                    },
                ) { Text(if (exportingAll) "Exporting…" else "Export unexported archive") }
            }
            SwitchRow("Include the full article text", fullText) { fullText = it; prefs.includeFullText = it }
            SwitchRow("Archive articles when you finish them", archiveOnFinish) { archiveOnFinish = it; prefs.archiveOnFinish = it }
            OutlinedTextField(
                value = tags,
                onValueChange = { tags = it; prefs.defaultTags = it },
                label = { Text("Tags added to every note (comma separated)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider()
            Text("Reading", style = MaterialTheme.typography.titleMedium)
            Text("Text size: $textSize")
            Slider(
                value = textSize.toFloat(),
                onValueChange = { textSize = it.toInt(); prefs.textSize = textSize },
                valueRange = 12f..30f,
                steps = 17,
            )

            HorizontalDivider()
            Text("Desktop inbox", style = MaterialTheme.typography.titleMedium)
            Text(
                "Send articles from Chrome on your PC: a bookmark button adds the page to your inbox (a small Google Apps " +
                    "Script in your own Google account), and Miscellany collects the links whenever you open it. " +
                    "Setup steps are under \"Desktop inbox\" in the app's README. To connect, share the inbox setup page to " +
                    "Miscellany, or paste its address here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = inbox,
                onValueChange = { inbox = it; inboxResult = null },
                label = { Text("Inbox address (…/exec?key=…)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    enabled = !checkingInbox,
                    onClick = {
                        val address = if (inbox.isBlank()) null else Inbox.addressFrom(inbox)
                        if (inbox.isNotBlank() && address == null) {
                            inboxResult = "That isn't an inbox address. It starts with https://script.google.com/macros/ and ends with ?key=…"
                            return@Button
                        }
                        prefs.inboxAddress = address
                        inbox = address.orEmpty()
                        if (address == null) {
                            inboxResult = "Desktop inbox turned off."
                            return@Button
                        }
                        checkingInbox = true
                        inboxResult = null
                        scope.launch {
                            inboxResult = try {
                                when (val n = App.instance.repo.checkInbox()) {
                                    null, 0 -> "Connected. No links waiting."
                                    1 -> "Connected. Saved 1 link to the Library."
                                    else -> "Connected. Saved $n links to the Library."
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                "Couldn't reach the inbox: ${e.message}"
                            }
                            checkingInbox = false
                        }
                    },
                ) { Text(if (checkingInbox) "Checking…" else "Save and check now") }
            }
            inboxResult?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

            HorizontalDivider()
            Text("Feeds", style = MaterialTheme.typography.titleMedium)
            SwitchRow("Refresh feeds and the desktop inbox in the background every 6 hours", bgRefresh) {
                bgRefresh = it
                prefs.backgroundRefresh = it
                RefreshWorker.schedule(ctx, it)
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
