package app.calorielog.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.calorielog.R
import app.calorielog.chat.Entry
import app.calorielog.chat.ModelEntry
import app.calorielog.chat.ProposalEntry
import app.calorielog.chat.ToolResultEntry
import app.calorielog.chat.UserEntry
import app.calorielog.core.LogRow
import app.calorielog.ui.common.SetupNotice
import app.calorielog.ui.common.TotalsPanel
import app.calorielog.ui.common.messageRes
import app.calorielog.ui.common.pointsToSettings
import app.calorielog.ui.media.rememberPhotoPickers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One conversation: messages, proposal cards, and the input row. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: ChatState,
    loadImage: (String) -> ByteArray?,
    onSend: (String, List<ByteArray>) -> Boolean,
    onRetrySend: () -> Unit,
    onEditRow: (String, Int, LogRow) -> Unit,
    onRemoveRow: (String, Int) -> Unit,
    onLogIt: (String) -> Unit,
    onKeep: (String) -> Unit,
    onBack: () -> Unit,
    onReferences: () -> Unit,
    onSettings: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    var attached by remember { mutableStateOf(listOf<ByteArray>()) }
    var askForName by rememberSaveable { mutableStateOf(false) }
    val pickers = rememberPhotoPickers { photos -> attached = attached + photos }
    val listState = rememberLazyListState()

    // Function results are for the agent, and an empty agent turn has nothing to show.
    val visible: List<Entry> = state.entries.filter {
        it !is ToolResultEntry && !(it is ModelEntry && it.text.isBlank() && it.sources.isEmpty())
    }
    val itemCount = visible.size + if (state.sending) 1 else 0
    LaunchedEffect(itemCount) {
        if (itemCount > 0) listState.animateScrollToItem(itemCount - 1)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.name ?: stringResource(R.string.chat_temporary)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
                actions = {
                    if (state.exists) {
                        TextButton(onClick = onReferences) { Text(stringResource(R.string.references)) }
                        if (state.isTemporary) {
                            TextButton(onClick = { askForName = true }, enabled = !state.sending) {
                                Text(stringResource(R.string.chat_keep))
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (!state.exists) {
                Text(stringResource(R.string.chat_not_found), modifier = Modifier.padding(16.dp))
                return@Column
            }
            TotalsPanel(state.totals, state.targets, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            SetupNotice(state.missing, onSettings, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visible, key = { it.id }) { entry ->
                    when (entry) {
                        is UserEntry -> UserBubble(entry.text, entry.images, loadImage, entry.unsent, state.sending, onRetrySend)
                        is ModelEntry -> AgentBubble(entry)
                        is ProposalEntry -> ProposalCard(
                            card = entry,
                            enabled = !state.sending,
                            onEditRow = { index, row -> onEditRow(entry.id, index, row) },
                            onRemoveRow = { index -> onRemoveRow(entry.id, index) },
                            onLogIt = { onLogIt(entry.id) },
                        )
                        is ToolResultEntry -> Unit
                    }
                }
                if (state.sending) {
                    item(key = "pending") { PendingTurn(state.pendingText, state.pendingImages) }
                }
            }

            state.sendError?.let { error ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(error.messageRes()),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (error.pointsToSettings()) {
                        TextButton(onClick = onSettings) { Text(stringResource(R.string.settings)) }
                    }
                }
            }

            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (attached.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.chat_photos_attached, attached.size), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { attached = emptyList() }) { Text(stringResource(R.string.action_remove)) }
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text(stringResource(R.string.chat_input_hint)) },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = pickers.openCamera) { Text(stringResource(R.string.chat_camera)) }
                    TextButton(onClick = pickers.openGallery) { Text(stringResource(R.string.chat_gallery)) }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = {
                            if (onSend(text, attached)) {
                                text = ""
                                attached = emptyList()
                            }
                        },
                        enabled = !state.sending && (text.isNotBlank() || attached.isNotEmpty()),
                    ) { Text(stringResource(R.string.chat_send)) }
                }
            }
        }
    }

    if (askForName) {
        NameDialog(
            title = stringResource(R.string.chat_keep_title),
            initial = "",
            onConfirm = { name ->
                askForName = false
                onKeep(name)
            },
            onDismiss = { askForName = false },
        )
    }
}

@Composable
private fun UserBubble(
    text: String,
    images: List<String>,
    loadImage: (String) -> ByteArray?,
    unsent: Boolean,
    sending: Boolean,
    onRetry: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.widthIn(max = 300.dp)) {
            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (images.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        images.take(3).forEach { Thumbnail(it, loadImage) }
                    }
                }
                if (text.isNotBlank()) Text(text)
            }
        }
        if (unsent) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.chat_not_sent), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onRetry, enabled = !sending) { Text(stringResource(R.string.action_try_again)) }
            }
        }
    }
}

@Composable
private fun Thumbnail(fileName: String, loadImage: (String) -> ByteArray?) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, fileName) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                loadImage(fileName)?.let { bytes ->
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    val shown = bitmap
    if (shown != null) {
        Image(
            bitmap = shown,
            contentDescription = stringResource(R.string.chat_photo),
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(88.dp).clip(RoundedCornerShape(8.dp)),
        )
    } else {
        Box(Modifier.size(88.dp))
    }
}

@Composable
private fun AgentBubble(entry: ModelEntry) {
    val uriHandler = LocalUriHandler.current
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.widthIn(max = 320.dp)) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (entry.text.isNotBlank()) Text(entry.text)
            if (entry.sources.isNotEmpty()) {
                Text(stringResource(R.string.chat_sources), style = MaterialTheme.typography.labelSmall)
                entry.sources.forEach { source ->
                    Text(
                        source.title,
                        color = MaterialTheme.colorScheme.primary,
                        textDecoration = TextDecoration.Underline,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.clickable { runCatching { uriHandler.openUri(source.url) } },
                    )
                }
            }
        }
    }
}

/** Shown while the agent is replying: what the owner just sent, and a progress note. */
@Composable
private fun PendingTurn(text: String?, images: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!text.isNullOrBlank() || images > 0) {
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.widthIn(max = 300.dp)) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        if (images > 0) Text(stringResource(R.string.chat_photos_attached, images), style = MaterialTheme.typography.bodySmall)
                        if (!text.isNullOrBlank()) Text(text)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.chat_thinking), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Asks for a name, for keeping a chat or naming a new conversation or reference. */
@Composable
fun NameDialog(title: String, initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.chat_keep_name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.trim()) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
