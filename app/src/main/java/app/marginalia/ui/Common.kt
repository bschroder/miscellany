package app.marginalia.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.marginalia.data.ArticleSummary
import app.marginalia.data.readingTime
import app.marginalia.net.Urls
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

val HIGHLIGHT_COLORS = listOf(
    "yellow" to Color(0xFFFFD400),
    "green" to Color(0xFF50C878),
    "blue" to Color(0xFF50A0FF),
    "pink" to Color(0xFFFF69B4),
)

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun openUrl(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { ctx.toast("No app can open this link") }
}

fun shareText(ctx: Context, subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, text)
    ctx.startActivity(Intent.createChooser(send, null))
}

fun relTime(ms: Long): String =
    DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

data class RowAction(val label: String, val run: () -> Unit)

/** Gold when starred. */
val STAR_COLOR = Color(0xFFF5B400)

/** Star toggle for an article: filled and gold when starred, an outline otherwise. */
@Composable
fun StarButton(starred: Boolean, onToggle: () -> Unit) {
    IconButton(onClick = onToggle) {
        if (starred) Icon(Icons.Filled.Star, "Unstar", tint = STAR_COLOR)
        else Icon(Icons.Outlined.StarBorder, "Star")
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArticleRow(
    a: ArticleSummary,
    source: String?,
    onOpen: () -> Unit,
    actions: List<RowAction>,
    trailing: (@Composable () -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        ListItem(
            modifier = Modifier.combinedClickable(onClick = onOpen, onLongClick = { menu = true }),
            overlineContent = {
                val bits = listOfNotNull(source, relTime(a.publishedAt ?: a.addedAt), readingTime(a.wordCount))
                Text(bits.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            headlineContent = {
                Text(
                    a.title,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (a.isRead) FontWeight.Normal else FontWeight.SemiBold,
                    color = if (a.isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            },
            supportingContent = a.summary?.let { s -> { Text(s, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
            trailingContent = if (a.imageUrl == null && trailing == null) null else {
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        a.imageUrl?.let { Thumbnail(it) }
                        trailing?.invoke()
                    }
                }
            },
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            actions.forEach { act ->
                DropdownMenuItem(text = { Text(act.label) }, onClick = { menu = false; act.run() })
            }
        }
    }
    HorizontalDivider()
}

/** The article's preview picture, cropped to a square; leaves no gap when it can't be loaded. */
@Composable
private fun Thumbnail(url: String) {
    var failed by remember(url) { mutableStateOf(false) }
    if (failed) return
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onError = { failed = true },
        modifier = Modifier.size(80.dp).clip(RoundedCornerShape(4.dp)),
    )
}

@Composable
fun EmptyState(title: String, body: String) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** Dialog asking for a web address; runs [action] and shows its error if it fails. */
@Composable
fun UrlDialog(
    title: String,
    label: String,
    confirm: String,
    onDismiss: () -> Unit,
    action: suspend (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val clip = runCatching { clipboard.getText()?.text }.getOrNull()
        clip?.let { Urls.findIn(it) }?.let { text = it }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; error = null },
                    label = { Text(label) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp))
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank() && !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            action(text.trim())
                        } catch (e: Exception) {
                            error = e.message ?: "Something went wrong."
                            busy = false
                        }
                    }
                },
            ) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
