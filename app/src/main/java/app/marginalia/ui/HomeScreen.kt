package app.marginalia.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marginalia.App
import app.marginalia.data.ArticleSummary
import app.marginalia.data.Feed
import app.marginalia.data.STATE_ARCHIVED
import app.marginalia.data.STATE_FEED
import app.marginalia.data.STATE_SAVED
import app.marginalia.data.isLocalUrl
import app.marginalia.files.Picker
import app.marginalia.net.Urls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Tab(val label: String, val icon: ImageVector) {
    Feeds("Feeds", Icons.Filled.RssFeed),
    Library("Library", Icons.Filled.Bookmarks),
    Archive("Archive", Icons.Filled.Archive),
    Search("Search", Icons.Filled.Search),
}

/** Refresh feeds at most once per app start from the home screen. */
private var refreshedThisLaunch = false

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(openArticle: (Long) -> Unit, openFeeds: () -> Unit, openSettings: () -> Unit) {
    val app = App.instance
    val repo = app.repo
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableStateOf(Tab.Library) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var selectedFeed by rememberSaveable { mutableStateOf<Long?>(null) }
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    var libraryStarredOnly by rememberSaveable { mutableStateOf(false) }
    var archiveStarredOnly by rememberSaveable { mutableStateOf(false) }
    val feeds by repo.feeds.collectAsStateWithLifecycle(emptyList())
    val feedNames = remember(feeds) { feeds.associate { it.id to it.title } }

    val refresh: () -> Unit = {
        if (!refreshing) {
            scope.launch {
                refreshing = true
                val inbox = runCatching { repo.checkInbox() }
                val errors = runCatching { repo.refreshAll() }.getOrElse { listOf(it.message ?: "Refresh failed") }
                refreshing = false
                inbox.exceptionOrNull()?.let { ctx.toast("Desktop inbox: ${it.message}") }
                inbox.getOrNull()?.takeIf { it > 0 }?.let { ctx.toast("$it link(s) from your desktop saved") }
                if (errors.isNotEmpty()) ctx.toast("${errors.size} feed(s) couldn't be refreshed. See Manage feeds.")
            }
        }
    }

    var importing by remember { mutableStateOf(false) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                importing = true
                try {
                    val file = withContext(Dispatchers.IO) { Picker.read(ctx, uri) }
                    val id = repo.importFile(file)
                    openArticle(id)
                } catch (e: Exception) {
                    ctx.toast("Couldn't read the file: ${e.message}")
                }
                importing = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!refreshedThisLaunch) {
            refreshedThisLaunch = true
            if (repo.feedsStale()) refresh()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (tab == Tab.Library) "Miscellany" else tab.label) },
                actions = {
                    if (tab == Tab.Feeds) {
                        IconButton(onClick = refresh) { Icon(Icons.Filled.Refresh, "Refresh feeds") }
                        IconButton(onClick = {
                            scope.launch { repo.markAllRead(selectedFeed) }
                        }) { Icon(Icons.Filled.DoneAll, "Mark all read") }
                        IconButton(onClick = openFeeds) { Icon(Icons.Filled.Tune, "Manage feeds") }
                    }
                    if (tab == Tab.Library) {
                        IconButton(onClick = { if (!importing) pickFile.launch(Picker.MIME_TYPES) }) {
                            Icon(Icons.Filled.FileOpen, "Open a file (PDF, Word, EPUB, HTML, text)")
                        }
                    }
                    IconButton(onClick = openSettings) { Icon(Icons.Filled.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            when (tab) {
                Tab.Feeds -> FloatingActionButton(onClick = { dialog = "feed" }) { Icon(Icons.Filled.Add, "Add feed") }
                Tab.Library -> ExtendedFloatingActionButton(
                    onClick = { dialog = "link" },
                    icon = { Icon(Icons.Filled.Add, null) },
                    text = { Text("Save link") },
                )
                else -> {}
            }
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (importing) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter).zIndex(1f))
            when (tab) {
                Tab.Feeds -> FeedItemsTab(
                    feeds = feeds,
                    feedNames = feedNames,
                    selectedFeed = selectedFeed,
                    onSelectFeed = { selectedFeed = it },
                    unreadOnly = unreadOnly,
                    onUnreadOnly = { unreadOnly = it },
                    refreshing = refreshing,
                    onRefresh = refresh,
                    openArticle = openArticle,
                )
                Tab.Library -> StateTab(
                    STATE_SAVED, openArticle,
                    starredOnly = libraryStarredOnly,
                    onStarredOnly = { libraryStarredOnly = it },
                    emptyTitle = "Nothing saved yet",
                    emptyBody = "Tap Save link, open a file (PDF, Word, EPUB, HTML, text) with the file button above, or use Share > Save to Miscellany from your browser. Feed items you bookmark land here too.",
                )
                Tab.Archive -> StateTab(
                    STATE_ARCHIVED, openArticle,
                    starredOnly = archiveStarredOnly,
                    onStarredOnly = { archiveStarredOnly = it },
                    emptyTitle = "Archive is empty",
                    emptyBody = "Finished articles move here after you export them to Obsidian.",
                )
                Tab.Search -> SearchTab(feedNames, openArticle)
            }
        }
    }

    when (dialog) {
        "link" -> UrlDialog(
            title = "Save a link",
            label = "Article address",
            confirm = "Save",
            onDismiss = { dialog = null },
        ) { url ->
            val id = repo.saveUrl(url)
            dialog = null
            openArticle(id)
        }
        "feed" -> UrlDialog(
            title = "Add a feed",
            label = "Site or feed address",
            confirm = "Add",
            onDismiss = { dialog = null },
        ) { url ->
            val feed = repo.addFeed(url)
            dialog = null
            selectedFeed = null
            ctx.toast("Added ${feed.title}")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedItemsTab(
    feeds: List<Feed>,
    feedNames: Map<Long, String>,
    selectedFeed: Long?,
    onSelectFeed: (Long?) -> Unit,
    unreadOnly: Boolean,
    onUnreadOnly: (Boolean) -> Unit,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    openArticle: (Long) -> Unit,
) {
    val app = App.instance
    val repo = app.repo
    val ctx = LocalContext.current
    val items by remember(selectedFeed, unreadOnly) { repo.feedItems(selectedFeed, unreadOnly) }
        .collectAsStateWithLifecycle(emptyList())

    Column(Modifier.fillMaxSize()) {
        if (feeds.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            ) {
                item { FilterChip(selected = unreadOnly, onClick = { onUnreadOnly(!unreadOnly) }, label = { Text("Unread") }) }
                item { FilterChip(selected = selectedFeed == null, onClick = { onSelectFeed(null) }, label = { Text("All") }) }
                items(feeds, key = { it.id }) { f ->
                    FilterChip(selected = selectedFeed == f.id, onClick = { onSelectFeed(f.id) }, label = { Text(f.title, maxLines = 1) })
                }
            }
        }
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
            when {
                feeds.isEmpty() -> EmptyState("No feeds yet", "Tap + and paste a site or feed address, or import an OPML file under Manage feeds.")
                items.isEmpty() -> EmptyState(if (unreadOnly) "All caught up" else "No items", "Pull down to refresh.")
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(items, key = { it.id }) { a ->
                        ArticleRow(
                            a = a,
                            source = a.feedId?.let { feedNames[it] } ?: a.siteName,
                            onOpen = { openArticle(a.id) },
                            actions = buildList {
                                add(RowAction(if (a.isRead) "Mark unread" else "Mark read") {
                                    app.appScope.launch { repo.markRead(a.id, !a.isRead) }
                                })
                                if (a.state != STATE_ARCHIVED) add(RowAction("Archive, don't export") {
                                    app.appScope.launch { repo.archiveWithoutExport(a.id) }
                                    ctx.toast("Archived without exporting")
                                })
                                add(RowAction("Open in browser") { openUrl(ctx, a.url) })
                            },
                            trailing = {
                                IconButton(onClick = {
                                    if (a.state == STATE_FEED) {
                                        app.appScope.launch { repo.saveFromFeed(a.id) }
                                        ctx.toast("Saved to Library")
                                    } else if (a.state == STATE_SAVED) {
                                        app.appScope.launch { repo.setState(a.id, STATE_FEED) }
                                    }
                                }) {
                                    if (a.state == STATE_FEED) Icon(Icons.Outlined.BookmarkBorder, "Save")
                                    else Icon(Icons.Filled.Bookmark, "Saved")
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StateTab(
    state: Int,
    openArticle: (Long) -> Unit,
    starredOnly: Boolean,
    onStarredOnly: (Boolean) -> Unit,
    emptyTitle: String,
    emptyBody: String,
) {
    val app = App.instance
    val repo = app.repo
    val ctx = LocalContext.current
    val items by remember(state, starredOnly) { repo.byState(state, starredOnly) }.collectAsStateWithLifecycle(emptyList())
    var toDelete by remember { mutableStateOf<ArticleSummary?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp)) {
            FilterChip(
                selected = starredOnly,
                onClick = { onStarredOnly(!starredOnly) },
                label = { Text("Starred") },
                leadingIcon = { Icon(if (starredOnly) Icons.Filled.Star else Icons.Outlined.StarBorder, null, Modifier.size(18.dp)) },
            )
        }
        when {
            items.isEmpty() && starredOnly -> EmptyState(
                "No starred articles here",
                "Tap the star on an article, here or in the reader, to find it again with this filter.",
            )
            items.isEmpty() -> EmptyState(emptyTitle, emptyBody)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                items(items, key = { it.id }) { a ->
                    val actions = buildList {
                        add(RowAction(if (a.starred) "Unstar" else "Star") { app.appScope.launch { repo.setStarred(a.id, !a.starred) } })
                        if (state == STATE_SAVED) add(RowAction("Archive") { app.appScope.launch { repo.setState(a.id, STATE_ARCHIVED) } })
                        if (state == STATE_SAVED) add(RowAction("Archive, don't export") { app.appScope.launch { repo.archiveWithoutExport(a.id) } })
                        if (state == STATE_ARCHIVED) add(RowAction("Move to Library") { app.appScope.launch { repo.setState(a.id, STATE_SAVED) } })
                        add(RowAction(if (a.isRead) "Mark unread" else "Mark read") { app.appScope.launch { repo.markRead(a.id, !a.isRead) } })
                        if (!isLocalUrl(a.url)) add(RowAction("Open in browser") { openUrl(ctx, a.url) })
                        add(RowAction("Delete") { toDelete = a })
                    }
                    ArticleRow(
                        a = a,
                        source = listOfNotNull(a.siteName ?: Urls.host(a.url), when {
                            a.exportedAt != null -> "exported"
                            a.skipExport -> "not exported"
                            else -> null
                        }).joinToString(" · "),
                        onOpen = { openArticle(a.id) },
                        actions = actions,
                        trailing = { StarButton(a.starred) { app.appScope.launch { repo.setStarred(a.id, !a.starred) } } },
                    )
                }
            }
        }
    }

    toDelete?.let { a ->
        ConfirmDialog(
            title = "Delete article?",
            body = "\"${a.title}\" and its highlights and notes will be deleted from the app. Notes already exported to Obsidian stay there.",
            confirm = "Delete",
            onConfirm = { app.appScope.launch { repo.delete(a.id) } },
            onDismiss = { toDelete = null },
        )
    }
}

@Composable
private fun SearchTab(feedNames: Map<Long, String>, openArticle: (Long) -> Unit) {
    val repo = App.instance.repo
    var query by rememberSaveable { mutableStateOf("") }
    var includeFeed by rememberSaveable { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<ArticleSummary>>(emptyList()) }

    LaunchedEffect(query, includeFeed) {
        delay(250)
        results = repo.search(query, includeFeed)
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
            placeholder = { Text("Titles, text, highlights, notes, tags") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") }
            },
            singleLine = true,
        )
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            FilterChip(selected = includeFeed, onClick = { includeFeed = !includeFeed }, label = { Text("Include unsaved feed items") })
        }
        when {
            query.isBlank() -> EmptyState("Search your reading", "Searches saved and archived articles, including your highlights and notes.")
            results.isEmpty() -> EmptyState("No matches", "Try another word.")
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(results, key = { it.id }) { a ->
                    val where = when (a.state) {
                        STATE_SAVED -> "Library"
                        STATE_ARCHIVED -> "Archive"
                        else -> "Feed"
                    }
                    ArticleRow(
                        a = a,
                        source = listOfNotNull(a.feedId?.let { feedNames[it] } ?: a.siteName, where, if (a.starred) "★" else null).joinToString(" · "),
                        onOpen = { openArticle(a.id) },
                        actions = emptyList(),
                    )
                }
            }
        }
    }
}
