package app.calorielog.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.calorielog.R
import app.calorielog.ui.common.messageRes
import kotlinx.coroutines.delay

/** What the chat screen needs to offer voice input. */
data class VoiceControls(
    val state: VoiceState,
    val onStart: () -> Unit,
    val onStop: () -> Unit,
    val onCancel: () -> Unit,
    val onRetry: () -> Unit,
    val onTranscriptUsed: () -> Unit,
)

/** Starts a recording, asking for the microphone the first time. */
@Composable
fun rememberMicStart(onStart: () -> Unit, onRefused: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onStart() else onRefused()
    }
    return {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onStart()
        } else {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

/** The microphone in the text box: tap to speak, tap again to finish. */
@Composable
fun MicButton(voice: VoiceControls) {
    when (voice.state.phase) {
        is VoicePhase.Recording -> IconButton(onClick = voice.onStop) {
            Icon(
                painterResource(R.drawable.ic_stop),
                contentDescription = stringResource(R.string.voice_stop),
                tint = MaterialTheme.colorScheme.error,
            )
        }
        VoicePhase.Transcribing -> CircularProgressIndicator(modifier = Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
        else -> IconButton(onClick = voice.onStart) {
            Icon(painterResource(R.drawable.ic_mic), contentDescription = stringResource(R.string.voice_start))
        }
    }
}

/** A line above the text box saying what the microphone is doing, or what went wrong. */
@Composable
fun VoiceStatus(voice: VoiceControls, onSettings: () -> Unit) {
    val phase = voice.state.phase
    if (phase == VoicePhase.Idle) return

    val recording = phase as? VoicePhase.Recording
    // The screen must not switch off halfway through a sentence.
    val view = LocalView.current
    DisposableEffect(recording != null) {
        view.keepScreenOn = recording != null
        onDispose { view.keepScreenOn = false }
    }

    val message = when (phase) {
        is VoicePhase.Recording -> {
            val seconds by produceState(0L, phase.startedAt) {
                while (true) {
                    value = ((System.currentTimeMillis() - phase.startedAt) / 1000).coerceAtLeast(0)
                    delay(500)
                }
            }
            stringResource(R.string.voice_listening, "%d:%02d".format(seconds / 60, seconds % 60))
        }
        VoicePhase.Transcribing -> stringResource(R.string.voice_writing)
        is VoicePhase.Failed -> stringResource(
            when (phase.problem) {
                VoiceProblem.SETUP -> R.string.setup_missing_key
                VoiceProblem.PERMISSION -> R.string.voice_no_permission
                VoiceProblem.MICROPHONE -> R.string.voice_no_microphone
                VoiceProblem.NO_SPEECH -> R.string.voice_no_speech
                VoiceProblem.GEMINI -> phase.error?.messageRes() ?: R.string.send_other
            },
        )
        VoicePhase.Idle -> ""
    }

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = if (phase is VoicePhase.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (phase is VoicePhase.Failed) {
            if (phase.canRetry) TextButton(onClick = voice.onRetry) { Text(stringResource(R.string.action_try_again)) }
            if (phase.problem == VoiceProblem.SETUP) TextButton(onClick = onSettings) { Text(stringResource(R.string.settings)) }
        }
        TextButton(onClick = voice.onCancel) {
            Text(stringResource(if (phase is VoicePhase.Failed) R.string.action_ok else R.string.action_cancel))
        }
    }
}
