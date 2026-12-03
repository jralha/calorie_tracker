package app.calorielog.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.calorielog.R
import app.calorielog.core.RowRules
import java.time.LocalDate

/** Asks which day a card belongs to: today, or an earlier day chosen on a calendar. */
@Composable
fun LogDateDialog(
    cardDate: LocalDate,
    today: LocalDate,
    onToday: () -> Unit,
    onDate: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }

    if (picking) {
        PreviousDateDialog(PreviousDate.startingAt(cardDate, today), today, onDate, onDismiss)
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.log_when_title)) },
            text = {
                Column {
                    Button(onClick = onToday, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.log_today)) }
                    OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.log_previous_date))
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviousDateDialog(initial: LocalDate, today: LocalDate, onDate: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = PreviousDate.toMillis(initial),
        yearRange = RowRules.MIN_DATE.year..today.year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = PreviousDate.canPick(utcTimeMillis, today)
            override fun isSelectableYear(year: Int) = year in RowRules.MIN_DATE.year..today.year
        },
    )
    val selected = picker.selectedDateMillis?.takeIf { PreviousDate.canPick(it, today) }

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { selected?.let { onDate(PreviousDate.fromMillis(it)) } }, enabled = selected != null) {
                Text(stringResource(R.string.card_log_it))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    ) {
        DatePicker(state = picker)
    }
}
