package app.calorielog.ui.settings

import androidx.annotation.StringRes
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import app.calorielog.R
import app.calorielog.update.UpdateProblem
import app.calorielog.update.UpdateState
import java.io.File

/** The installed version and the button that moves the app to the latest release. */
@Composable
fun UpdateSection(
    installedVersion: String,
    state: UpdateState,
    onUpdate: () -> Unit,
    onRequestInstall: () -> Unit,
    onInstall: (File) -> Unit,
) {
    // Opens the installer once when a download finishes while this screen is showing.
    LaunchedEffect(state) {
        if (state is UpdateState.Ready && state.installRequested) onInstall(state.file)
    }

    Text(stringResource(R.string.update_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.update_installed, installedVersion), style = MaterialTheme.typography.bodyMedium)

    val status = when (state) {
        UpdateState.Idle -> null
        UpdateState.Checking -> stringResource(R.string.update_checking)
        UpdateState.UpToDate -> stringResource(R.string.update_up_to_date)
        is UpdateState.Downloading -> stringResource(R.string.update_downloading, state.version.toString(), state.percent)
        is UpdateState.Ready -> stringResource(R.string.update_ready, state.version.toString())
        is UpdateState.Failed -> stringResource(state.problem.messageRes())
    }
    status?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodyMedium,
            color = if (state is UpdateState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }

    if (state is UpdateState.Ready) {
        Button(onClick = onRequestInstall) { Text(stringResource(R.string.update_install)) }
    } else {
        Button(onClick = onUpdate, enabled = state != UpdateState.Checking && state !is UpdateState.Downloading) {
            Text(stringResource(R.string.update_button))
        }
    }
}

@StringRes
private fun UpdateProblem.messageRes(): Int = when (this) {
    UpdateProblem.NO_NETWORK -> R.string.failure_no_network
    UpdateProblem.NO_RELEASE -> R.string.update_no_release
    UpdateProblem.SERVER -> R.string.update_server_error
    UpdateProblem.BAD_DOWNLOAD -> R.string.update_bad_download
}
