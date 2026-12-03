package app.calorielog.ui.references

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.calorielog.R
import app.calorielog.chat.RefScope
import app.calorielog.chat.Reference
import app.calorielog.chat.ReferenceKind
import app.calorielog.chat.ReferenceStore
import app.calorielog.ui.chat.NameDialog
import app.calorielog.ui.media.rememberPdfPicker
import app.calorielog.ui.media.rememberPhotoPickers

/** What the owner is in the middle of doing on this screen. */
private sealed interface Step {
    data class NewText(val scope: RefScope) : Step
    data class EditText(val scope: RefScope, val reference: Reference) : Step
    class NamePhotos(val scope: RefScope, val photos: List<ByteArray>) : Step
    class NamePdf(val scope: RefScope, val bytes: ByteArray) : Step
    data class Rename(val scope: RefScope, val reference: Reference) : Step
    data class Remove(val scope: RefScope, val reference: Reference) : Step
}

/** Where picked files should go: a new reference in a scope, or a replacement for an existing one. */
private data class PickTarget(val scope: RefScope, val replaceId: String? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReferencesScreen(
    state: ReferencesState,
    conversationScope: RefScope?,
    onAddText: (RefScope, String, String) -> Unit,
    onAddImages: (RefScope, String, List<ByteArray>) -> Unit,
    onAddPdf: (RefScope, String, ByteArray) -> Unit,
    onRename: (RefScope, String, String) -> Unit,
    onReplaceText: (RefScope, String, String) -> Unit,
    onReplaceImages: (RefScope, String, List<ByteArray>) -> Unit,
    onReplacePdf: (RefScope, String, ByteArray) -> Unit,
    onRemove: (RefScope, String) -> Unit,
    onDismissProblem: () -> Unit,
    onBack: () -> Unit,
) {
    var step by remember { mutableStateOf<Step?>(null) }
    var target by remember { mutableStateOf<PickTarget?>(null) }

    val photoPickers = rememberPhotoPickers(maxPhotos = ReferenceStore.MAX_IMAGES) { photos ->
        val picked = target
        if (picked != null && photos.isNotEmpty()) {
            if (picked.replaceId != null) onReplaceImages(picked.scope, picked.replaceId, photos) else step = Step.NamePhotos(picked.scope, photos)
        }
    }
    val openPdfPicker = rememberPdfPicker { bytes ->
        val picked = target
        if (picked != null) {
            if (picked.replaceId != null) onReplacePdf(picked.scope, picked.replaceId, bytes) else step = Step.NamePdf(picked.scope, bytes)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.references)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val sectionActions = SectionActions(
                onAddText = { scope -> step = Step.NewText(scope) },
                onCamera = { scope ->
                    target = PickTarget(scope)
                    photoPickers.openCamera()
                },
                onGallery = { scope ->
                    target = PickTarget(scope)
                    photoPickers.openGallery()
                },
                onPdf = { scope ->
                    target = PickTarget(scope)
                    openPdfPicker()
                },
                onRename = { scope, reference -> step = Step.Rename(scope, reference) },
                onReplace = { scope, reference ->
                    when (reference.kind) {
                        ReferenceKind.TEXT -> step = Step.EditText(scope, reference)
                        ReferenceKind.IMAGES -> {
                            target = PickTarget(scope, reference.id)
                            photoPickers.openGallery()
                        }
                        ReferenceKind.PDF -> {
                            target = PickTarget(scope, reference.id)
                            openPdfPicker()
                        }
                    }
                },
                onRemove = { scope, reference -> step = Step.Remove(scope, reference) },
            )

            if (state.showsConversationSection && conversationScope != null) {
                val hint = when {
                    state.isTemporary -> stringResource(R.string.refs_temporary_hint)
                    else -> stringResource(R.string.refs_conversation_hint, state.conversationName.orEmpty())
                }
                Section(stringResource(R.string.refs_conversation), hint, conversationScope, state.conversation, sectionActions)
            }
            Section(
                stringResource(R.string.refs_general),
                stringResource(R.string.refs_general_hint),
                RefScope.General,
                state.general,
                sectionActions,
            )
        }
    }

    when (val current = step) {
        is Step.NewText -> TextDialog(
            initialName = "",
            initialText = "",
            askName = true,
            onConfirm = { name, text ->
                step = null
                onAddText(current.scope, name, text)
            },
            onDismiss = { step = null },
        )
        is Step.EditText -> TextDialog(
            initialName = current.reference.name,
            initialText = current.reference.text.orEmpty(),
            askName = false,
            onConfirm = { _, text ->
                step = null
                onReplaceText(current.scope, current.reference.id, text)
            },
            onDismiss = { step = null },
        )
        is Step.NamePhotos -> NameDialog(
            title = stringResource(R.string.refs_name_title),
            initial = "",
            onConfirm = { name ->
                step = null
                onAddImages(current.scope, name, current.photos)
            },
            onDismiss = { step = null },
        )
        is Step.NamePdf -> NameDialog(
            title = stringResource(R.string.refs_name_title),
            initial = "",
            onConfirm = { name ->
                step = null
                onAddPdf(current.scope, name, current.bytes)
            },
            onDismiss = { step = null },
        )
        is Step.Rename -> NameDialog(
            title = stringResource(R.string.refs_rename_title),
            initial = current.reference.name,
            onConfirm = { name ->
                step = null
                onRename(current.scope, current.reference.id, name)
            },
            onDismiss = { step = null },
        )
        is Step.Remove -> AlertDialog(
            onDismissRequest = { step = null },
            title = { Text(stringResource(R.string.refs_remove_title)) },
            text = { Text(current.reference.name) },
            confirmButton = {
                TextButton(
                    onClick = {
                        step = null
                        onRemove(current.scope, current.reference.id)
                    },
                ) { Text(stringResource(R.string.action_remove)) }
            },
            dismissButton = { TextButton(onClick = { step = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
        null -> Unit
    }

    state.problem?.let { problem ->
        AlertDialog(
            onDismissRequest = onDismissProblem,
            text = { Text(stringResource(problem.messageRes())) },
            confirmButton = { TextButton(onClick = onDismissProblem) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}

private class SectionActions(
    val onAddText: (RefScope) -> Unit,
    val onCamera: (RefScope) -> Unit,
    val onGallery: (RefScope) -> Unit,
    val onPdf: (RefScope) -> Unit,
    val onRename: (RefScope, Reference) -> Unit,
    val onReplace: (RefScope, Reference) -> Unit,
    val onRemove: (RefScope, Reference) -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Section(title: String, hint: String, scope: RefScope, references: List<Reference>, actions: SectionActions) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (references.isEmpty()) {
            Text(stringResource(R.string.refs_empty), style = MaterialTheme.typography.bodyMedium)
        }
        references.forEach { reference ->
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(reference.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        when (reference.kind) {
                            ReferenceKind.TEXT -> stringResource(R.string.refs_kind_text)
                            ReferenceKind.IMAGES -> stringResource(R.string.refs_kind_photos, reference.files.size)
                            ReferenceKind.PDF -> stringResource(R.string.refs_kind_pdf)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    reference.text?.takeIf { it.isNotBlank() }?.let {
                        Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    FlowRow {
                        TextButton(onClick = { actions.onRename(scope, reference) }) { Text(stringResource(R.string.action_rename)) }
                        TextButton(onClick = { actions.onReplace(scope, reference) }) { Text(stringResource(R.string.action_replace)) }
                        TextButton(onClick = { actions.onRemove(scope, reference) }) { Text(stringResource(R.string.action_remove)) }
                    }
                }
            }
        }
        FlowRow {
            TextButton(onClick = { actions.onAddText(scope) }) { Text(stringResource(R.string.refs_add_text)) }
            TextButton(onClick = { actions.onCamera(scope) }) { Text(stringResource(R.string.refs_add_camera)) }
            TextButton(onClick = { actions.onGallery(scope) }) { Text(stringResource(R.string.refs_add_gallery)) }
            TextButton(onClick = { actions.onPdf(scope) }) { Text(stringResource(R.string.refs_add_pdf)) }
        }
    }
}

/** A name and a block of text, for a text reference. */
@Composable
private fun TextDialog(
    initialName: String,
    initialText: String,
    askName: Boolean,
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var text by rememberSaveable { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.refs_text_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (askName) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.chat_keep_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.refs_kind_text)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 280.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim(), text) },
                enabled = text.isNotBlank() && (!askName || name.isNotBlank()),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@StringRes
private fun ReferenceProblem.messageRes(): Int = when (this) {
    ReferenceProblem.TOO_LARGE -> R.string.refs_problem_too_large
    ReferenceProblem.UNSUPPORTED_TYPE -> R.string.refs_problem_unsupported
    ReferenceProblem.BLANK_NAME -> R.string.refs_problem_blank_name
    ReferenceProblem.EMPTY -> R.string.refs_problem_empty
}
