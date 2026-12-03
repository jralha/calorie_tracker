package app.calorielog.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.calorielog.R
import app.calorielog.gemini.LookupRoute
import app.calorielog.settings.AppLanguage

/** One-time setup: the Gemini key and model, Google sign-in, the sheet, and the language. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsState,
    onSaveKey: (String) -> Unit,
    onChooseModel: (String) -> Unit,
    onCheckLookup: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSaveSheetLink: (String) -> Unit,
    onChooseLanguage: (AppLanguage) -> Unit,
    onBack: () -> Unit,
    updateSection: @Composable () -> Unit,
) {
    var key by rememberSaveable { mutableStateOf("") }
    var link by rememberSaveable { mutableStateOf("") }
    // Once a key is accepted it is not shown again.
    LaunchedEffect(state.keyStatus) { if (state.keyStatus == KeyStatus.OK) key = "" }
    LaunchedEffect(state.sheetStatus) { if (state.sheetStatus == SheetStatus.OK) link = "" }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Heading(R.string.settings_key_title)
            Status(state.keyStatus.messageRes(state.hasKey), isError = state.keyStatus.isError())
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text(stringResource(R.string.settings_key_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { onSaveKey(key) }, enabled = key.isNotBlank() && state.keyStatus != KeyStatus.CHECKING) {
                Text(stringResource(R.string.action_save))
            }

            HorizontalDivider()
            Heading(R.string.settings_model_title)
            Text(stringResource(R.string.settings_model_hint), style = MaterialTheme.typography.bodySmall)
            when {
                state.models.isNotEmpty() -> state.models.forEach { model ->
                    Choice(model.displayName, selected = model.id == state.model) { onChooseModel(model.id) }
                }
                state.model != null -> Text(state.model, style = MaterialTheme.typography.bodyMedium)
                else -> Text(stringResource(R.string.settings_models_unavailable), style = MaterialTheme.typography.bodyMedium)
            }

            HorizontalDivider()
            Heading(R.string.settings_lookup_title)
            Status(if (state.checkingLookup) R.string.lookup_checking else state.lookupRoute.messageRes(), isError = false)
            TextButton(onClick = onCheckLookup, enabled = state.hasKey && !state.checkingLookup) {
                Text(stringResource(R.string.lookup_check_again))
            }

            HorizontalDivider()
            Heading(R.string.settings_google_title)
            Status(
                if (state.googleAuthorized) R.string.settings_google_signed_in else R.string.settings_google_signed_out,
                isError = false,
            )
            if (state.signInFailed) Status(R.string.settings_google_failed, isError = true)
            if (state.googleAuthorized) {
                OutlinedButton(onClick = onSignOut) { Text(stringResource(R.string.settings_google_sign_out)) }
            } else {
                Button(onClick = onSignIn) { Text(stringResource(R.string.settings_google_sign_in)) }
            }

            HorizontalDivider()
            Heading(R.string.settings_sheet_title)
            Text(stringResource(R.string.settings_sheet_hint), style = MaterialTheme.typography.bodySmall)
            Status(state.sheetStatus.messageRes(), isError = state.sheetStatus.isError())
            OutlinedTextField(
                value = link,
                onValueChange = { link = it },
                label = { Text(stringResource(R.string.settings_sheet_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { onSaveSheetLink(link) }, enabled = link.isNotBlank() && state.sheetStatus != SheetStatus.CHECKING) {
                Text(stringResource(R.string.action_save))
            }

            HorizontalDivider()
            Heading(R.string.settings_language_title)
            Choice(stringResource(R.string.language_system), state.language == AppLanguage.SYSTEM) { onChooseLanguage(AppLanguage.SYSTEM) }
            Choice(stringResource(R.string.language_english), state.language == AppLanguage.ENGLISH) { onChooseLanguage(AppLanguage.ENGLISH) }
            Choice(stringResource(R.string.language_portuguese), state.language == AppLanguage.PORTUGUESE_BR) {
                onChooseLanguage(AppLanguage.PORTUGUESE_BR)
            }

            HorizontalDivider()
            updateSection()
        }
    }
}

@Composable
private fun Heading(@StringRes text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Status(@StringRes text: Int, isError: Boolean) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun Choice(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@StringRes
private fun KeyStatus.messageRes(hasKey: Boolean): Int = when (this) {
    KeyStatus.CHECKING -> R.string.settings_key_checking
    KeyStatus.BAD_KEY -> R.string.settings_key_bad
    KeyStatus.NO_NETWORK -> R.string.failure_no_network
    KeyStatus.OTHER -> R.string.settings_key_other
    KeyStatus.OK, KeyStatus.NONE -> if (hasKey) R.string.settings_key_saved else R.string.settings_key_none
}

private fun KeyStatus.isError(): Boolean = this == KeyStatus.BAD_KEY || this == KeyStatus.NO_NETWORK || this == KeyStatus.OTHER

@StringRes
private fun LookupRoute.messageRes(): Int = when (this) {
    LookupRoute.MAIN_MODEL -> R.string.lookup_main
    LookupRoute.FLASH_LITE_25 -> R.string.lookup_flash_lite
    LookupRoute.NONE -> R.string.lookup_none
    LookupRoute.UNKNOWN -> R.string.lookup_unknown
}

@StringRes
private fun SheetStatus.messageRes(): Int = when (this) {
    SheetStatus.NONE -> R.string.sheet_none
    SheetStatus.CHECKING -> R.string.sheet_checking
    SheetStatus.OK -> R.string.sheet_ok
    SheetStatus.BAD_LINK -> R.string.sheet_bad_link
    SheetStatus.NOT_FOUND -> R.string.failure_sheet_not_found
    SheetStatus.NO_ACCESS -> R.string.failure_no_access
    SheetStatus.NO_LOG_TAB -> R.string.failure_no_log_tab
    SheetStatus.UNEXPECTED_HEADERS -> R.string.failure_unexpected_headers
    SheetStatus.SIGN_IN_NEEDED -> R.string.failure_sign_in_needed
    SheetStatus.NO_NETWORK -> R.string.failure_no_network
    SheetStatus.ERROR -> R.string.failure_sheet_error
}

private fun SheetStatus.isError(): Boolean = this != SheetStatus.NONE && this != SheetStatus.CHECKING && this != SheetStatus.OK
