package app.calorielog.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.calorielog.R
import app.calorielog.chat.ProposalEntry
import app.calorielog.chat.ProposalState
import app.calorielog.core.LogRow
import app.calorielog.core.RowRules
import app.calorielog.ui.common.NumberText
import app.calorielog.ui.common.currentLocale
import app.calorielog.ui.common.messageRes
import java.time.LocalDate
import java.util.Locale

/** A proposal from the agent. Nothing is written until the owner taps "Log it". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProposalCard(
    card: ProposalEntry,
    enabled: Boolean,
    today: LocalDate,
    onEditRow: (Int, LogRow) -> Unit,
    onRemoveRow: (Int) -> Unit,
    onLogToday: () -> Unit,
    onLogOn: (LocalDate) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = currentLocale()
    var editing by rememberSaveable(card.id) { mutableStateOf(false) }
    var askingDate by rememberSaveable(card.id) { mutableStateOf(false) }
    if (askingDate && enabled && card.state == ProposalState.DRAFT) {
        LogDateDialog(
            cardDate = card.rows.firstOrNull()?.date ?: today,
            today = today,
            onToday = {
                askingDate = false
                onLogToday()
            },
            onDate = {
                askingDate = false
                onLogOn(it)
            },
            onDismiss = { askingDate = false },
        )
    }
    val canEdit = enabled &&
        (card.state == ProposalState.DRAFT || (card.state == ProposalState.FAILED && !card.unresolved))

    OutlinedCard(modifier = modifier.fillMaxWidth().alpha(if (card.state == ProposalState.SUPERSEDED) 0.5f else 1f)) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.card_title), style = MaterialTheme.typography.labelMedium)

            if (editing && canEdit) {
                RowEditor(
                    cardId = card.id,
                    rows = card.rows,
                    locale = locale,
                    today = today,
                    onApply = { edited ->
                        edited.forEachIndexed { index, row -> if (row != card.rows.getOrNull(index)) onEditRow(index, row) }
                    },
                    onDone = { editing = false },
                    onRemove = { index ->
                        if (card.rows.size == 1) editing = false
                        onRemoveRow(index)
                    },
                )
                return@Column
            }

            card.rows.forEach { RowLine(it, locale) }
            when (card.state) {
                ProposalState.DRAFT -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { askingDate = true }, enabled = enabled) { Text(stringResource(R.string.card_log_it)) }
                    OutlinedButton(onClick = { editing = true }, enabled = enabled) { Text(stringResource(R.string.card_edit)) }
                }
                ProposalState.LOGGING -> Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.card_logging), style = MaterialTheme.typography.bodyMedium)
                }
                ProposalState.LOGGED -> Text(
                    stringResource(R.string.card_logged),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                ProposalState.FAILED -> {
                    card.failure?.let {
                        Text(stringResource(it.messageRes()), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (card.unresolved) {
                        Text(stringResource(R.string.card_unresolved), style = MaterialTheme.typography.bodySmall)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onRetry, enabled = enabled) { Text(stringResource(R.string.action_try_again)) }
                        if (!card.unresolved) {
                            OutlinedButton(onClick = { editing = true }, enabled = enabled) { Text(stringResource(R.string.card_edit)) }
                        }
                        TextButton(onClick = onDismiss, enabled = enabled) { Text(stringResource(R.string.card_dismiss)) }
                    }
                }
                ProposalState.SUPERSEDED -> Text(stringResource(R.string.card_superseded), style = MaterialTheme.typography.bodySmall)
            }
            // A card being written stays until the write is settled.
            if (card.state != ProposalState.LOGGING) DeleteButton(enabled, onDelete, modifier = Modifier.align(Alignment.End))
        }
    }
}

@Composable
private fun RowLine(row: LogRow, locale: Locale) {
    Column {
        Text("${row.date} · ${row.description}", style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(R.string.card_kcal, NumberText.amount(row.kcal, locale)) + " · " +
                stringResource(R.string.card_protein, NumberText.amount(row.proteinG, locale)),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private data class RowDraft(val date: String, val description: String, val kcal: String, val protein: String) {
    fun parsedDate(today: LocalDate): LocalDate? =
        runCatching { LocalDate.parse(date.trim()) }.getOrNull()?.takeIf { RowRules.dateOk(it, today) }

    val parsedKcal: Double? get() = DecimalInput.parse(kcal)?.takeIf { it <= RowRules.MAX_KCAL }
    val parsedProtein: Double? get() = DecimalInput.parse(protein)?.takeIf { it <= RowRules.MAX_PROTEIN_G }
    val descriptionOk: Boolean get() = description.isNotBlank() && description.trim().length <= RowRules.MAX_DESCRIPTION_LENGTH

    fun toRow(today: LocalDate): LogRow? {
        val day = parsedDate(today) ?: return null
        if (!descriptionOk) return null
        return LogRow(day, description.trim(), parsedKcal ?: return null, parsedProtein ?: return null)
    }
}

/** Keeps what the owner has typed through a rotation, and while the card is scrolled out of view. */
private val draftsSaver = listSaver<SnapshotStateList<RowDraft>, String>(
    save = { drafts -> drafts.flatMap { listOf(it.date, it.description, it.kcal, it.protein) } },
    restore = { saved -> saved.chunked(4).map { RowDraft(it[0], it[1], it[2], it[3]) }.toMutableStateList() },
)

/** Edit fields for every row. A field that cannot be read is marked, and "Done" waits until all can. */
@Composable
private fun RowEditor(
    cardId: String,
    rows: List<LogRow>,
    locale: Locale,
    today: LocalDate,
    onApply: (List<LogRow>) -> Unit,
    onDone: () -> Unit,
    onRemove: (Int) -> Unit,
) {
    val drafts = rememberSaveable(cardId, rows, saver = draftsSaver) {
        rows.map {
            RowDraft(it.date.toString(), it.description, NumberText.editable(it.kcal, locale), NumberText.editable(it.proteinG, locale))
        }.toMutableStateList()
    }

    fun applyIfValid(): Boolean {
        val parsed = drafts.map { it.toRow(today) }
        if (parsed.any { it == null }) return false
        onApply(parsed.filterNotNull())
        return true
    }

    drafts.forEachIndexed { index, draft ->
        if (index > 0) HorizontalDivider()
        OutlinedTextField(
            value = draft.description,
            onValueChange = { drafts[index] = draft.copy(description = it) },
            label = { Text(stringResource(R.string.field_description)) },
            isError = !draft.descriptionOk,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = draft.kcal,
                onValueChange = { drafts[index] = draft.copy(kcal = it) },
                label = { Text(stringResource(R.string.field_kcal)) },
                isError = draft.parsedKcal == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = draft.protein,
                onValueChange = { drafts[index] = draft.copy(protein = it) },
                label = { Text(stringResource(R.string.field_protein)) },
                isError = draft.parsedProtein == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = draft.date,
            onValueChange = { drafts[index] = draft.copy(date = it) },
            label = { Text(stringResource(R.string.field_date)) },
            isError = draft.parsedDate(today) == null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(
            onClick = {
                // Keep what was typed in the other rows before this one goes.
                applyIfValid()
                onRemove(index)
            },
        ) { Text(stringResource(R.string.action_remove)) }
    }
    Button(onClick = { if (applyIfValid()) onDone() }) { Text(stringResource(R.string.card_done)) }
}
