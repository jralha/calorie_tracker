package app.calorielog.ui.start

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.calorielog.R
import app.calorielog.ui.common.SetupNotice
import app.calorielog.ui.common.TotalsPanel
import app.calorielog.ui.common.currentLocale
import app.calorielog.ui.common.messageRes
import java.time.format.DateTimeFormatter

/** Where the app opens: it asks whether this is a one-off meal or a recurring one. */
@Composable
fun StartScreen(
    state: StartState,
    onOneOff: () -> Unit,
    onRecurring: () -> Unit,
    onContinue: () -> Unit,
    onGeneralReferences: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onSettings: () -> Unit,
    bottomBar: @Composable () -> Unit,
) {
    val locale = currentLocale()
    Scaffold(bottomBar = bottomBar) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                Text(
                    state.today.format(DateTimeFormatter.ofPattern("EEE d MMM", locale)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            TotalsPanel(state.totals, state.targets)
            state.failure?.let {
                Text(stringResource(it.messageRes()), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            SetupNotice(state.missing, onSettings)

            // A meal the owner approved that is not known to be in the sheet stays here, however
            // old it is, until it is logged or dismissed.
            if (state.unsettled.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(R.string.unsettled_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(stringResource(R.string.unsettled_text), style = MaterialTheme.typography.bodyMedium)
                        state.unsettled.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    listOfNotNull(item.name ?: stringResource(R.string.chat_temporary), item.description.takeIf { it.isNotBlank() })
                                        .distinct().joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { onOpenConversation(item.id) }) { Text(stringResource(R.string.action_open)) }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.start_question), style = MaterialTheme.typography.titleMedium)
            Choice(stringResource(R.string.start_one_off), stringResource(R.string.start_one_off_hint), onOneOff)
            Choice(stringResource(R.string.start_recurring), stringResource(R.string.start_recurring_hint), onRecurring)

            if (state.canContinue) {
                TextButton(onClick = onContinue) {
                    val age = state.minutesSinceLastChat?.let { " · " + stringResource(R.string.start_continue_age, it.toInt()) }.orEmpty()
                    Text(stringResource(R.string.start_continue) + age)
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onGeneralReferences) { Text(stringResource(R.string.general_references)) }
                TextButton(onClick = onSettings) { Text(stringResource(R.string.settings)) }
            }
        }
    }
}

@Composable
private fun Choice(title: String, hint: String, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
