package app.marginalia.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marginalia.App
import app.marginalia.data.Feed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedsScreen(onBack: () -> Unit) {
    val app = App.instance
    val repo = app.repo
    val ctx = LocalContext.current
    val feeds by repo.feeds.collectAsStateWithLifecycle(emptyList())
    var adding by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<Feed?>(null) }
    var importing by remember { mutableStateOf(false) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        app.appScope.launch {
            val result = runCatching {
                val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Couldn't read the file.")
                repo.importOpml(text)
            }
            withContext(Dispatchers.Main) {
                importing = false
                result.fold(
                    onSuccess = { (ok, total) -> ctx.toast(if (total == 0) "No feeds found in that file" else "Imported $ok of $total feeds") },
                    onFailure = { ctx.toast("Import failed: ${it.message}") },
                )
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Manage feeds") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { importer.launch(arrayOf("*/*")) }) { Icon(Icons.Filled.FileOpen, "Import OPML") }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, "Add feed") }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                if (importing) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Importing feeds…", Modifier.padding(16.dp))
                }
                if (feeds.isEmpty()) {
                    EmptyState(
                        "No feeds",
                        "Add a site or feed address with +, or import an OPML file exported from another feed reader (top right).",
                    )
                } else {
                    LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
                        items(feeds, key = { it.id }) { f ->
                            ListItem(
                                headlineContent = { Text(f.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = {
                                    Column {
                                        Text(f.url, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (f.lastError != null) {
                                            Text("Last refresh failed: ${f.lastError}", color = MaterialTheme.colorScheme.error, maxLines = 2)
                                        } else if (f.lastFetched > 0) {
                                            Text("Updated ${relTime(f.lastFetched)}")
                                        }
                                    }
                                },
                                trailingContent = {
                                    IconButton(onClick = { toDelete = f }) { Icon(Icons.Filled.Delete, "Remove feed") }
                                },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }

    if (adding) {
        UrlDialog(
            title = "Add a feed",
            label = "Site or feed address",
            confirm = "Add",
            onDismiss = { adding = false },
        ) { url ->
            val feed = repo.addFeed(url)
            adding = false
            ctx.toast("Added ${feed.title}")
        }
    }

    toDelete?.let { f ->
        ConfirmDialog(
            title = "Remove feed?",
            body = "\"${f.title}\" and its unsaved items will be removed. Articles you saved or archived stay.",
            confirm = "Remove",
            onConfirm = { app.appScope.launch { repo.deleteFeed(f.id) } },
            onDismiss = { toDelete = null },
        )
    }
}
