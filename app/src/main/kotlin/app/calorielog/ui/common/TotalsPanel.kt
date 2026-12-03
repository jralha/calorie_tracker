package app.calorielog.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.calorielog.R
import app.calorielog.core.Targets
import app.calorielog.core.Totals
import app.calorielog.settings.SetupItem

/** Today's calories and protein against the sheet's targets. */
@Composable
fun TotalsPanel(totals: Totals?, targets: Targets?, modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Meter(stringResource(R.string.totals_kcal_today), totals?.kcal, targets?.kcal, grams = false)
            Meter(stringResource(R.string.totals_protein_today), totals?.proteinG, targets?.proteinG, grams = true)
        }
    }
}

@Composable
private fun Meter(label: String, value: Double?, target: Double?, grams: Boolean) {
    val locale = currentLocale()
    val text = when {
        value == null -> stringResource(R.string.totals_unknown)
        target == null ->
            if (grams) stringResource(R.string.totals_grams, NumberText.whole(value, locale)) else NumberText.whole(value, locale)
        else -> stringResource(
            if (grams) R.string.totals_of_grams else R.string.totals_of,
            NumberText.whole(value, locale),
            NumberText.whole(target, locale),
        )
    }
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        if (value != null && target != null && target > 0) {
            LinearProgressIndicator(
                progress = { (value / target).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

/** Lists the setup steps still missing, with a way into Settings. */
@Composable
fun SetupNotice(missing: List<SetupItem>, onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    if (missing.isEmpty()) return
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.titleSmall)
            missing.forEach { Text("• " + stringResource(it.messageRes()), style = MaterialTheme.typography.bodyMedium) }
            Button(onClick = onOpenSettings, modifier = Modifier.padding(top = 4.dp)) {
                Text(stringResource(R.string.setup_open_settings))
            }
        }
    }
}
