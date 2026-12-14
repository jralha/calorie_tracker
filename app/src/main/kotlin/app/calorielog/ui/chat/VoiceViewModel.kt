package app.calorielog.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.calorielog.chat.SendError
import app.calorielog.chat.toSendError
import app.calorielog.gemini.GeminiApi
import app.calorielog.gemini.GeminiError
import app.calorielog.gemini.Transcription
import app.calorielog.settings.KeyVault
import app.calorielog.settings.SettingsStore
import app.calorielog.voice.VoiceRecorder
import java.time.Clock
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class VoiceProblem { SETUP, PERMISSION, MICROPHONE, NO_SPEECH, GEMINI }

sealed interface VoicePhase {
    data object Idle : VoicePhase
    data class Recording(val startedAt: Long) : VoicePhase
    data object Transcribing : VoicePhase

    /** [error] says more when the problem is Gemini's; [canRetry] when the recording is still held. */
    data class Failed(val problem: VoiceProblem, val error: SendError? = null, val canRetry: Boolean = false) : VoicePhase
}

/** [transcript] is waiting to be put in the text box. */
data class VoiceState(val phase: VoicePhase = VoicePhase.Idle, val transcript: String? = null) {
    val busy: Boolean get() = phase is VoicePhase.Recording || phase == VoicePhase.Transcribing
}

/** What was dictated goes after what was already typed. */
fun appendTranscript(typed: String, transcript: String): String =
    if (typed.isBlank()) transcript else typed.trimEnd() + " " + transcript

/**
 * Speaking a message: record, have Gemini write it down, and hand the words to the text box. Nothing
 * is added to the conversation until the owner sends it.
 */
class VoiceViewModel(
    private val recorder: VoiceRecorder,
    private val gemini: GeminiApi,
    private val settings: SettingsStore,
    private val keyVault: KeyVault,
    private val clock: Clock,
) : ViewModel() {
    private val _state = MutableStateFlow(VoiceState())
    val state: StateFlow<VoiceState> = _state

    /** Held only until it has been written down, so a failure can be tried again. */
    private var recording: ByteArray? = null
    private var transcription: Job? = null

    fun start() {
        if (_state.value.busy) return
        recording = null
        if (keyVault.apiKey() == null || settings.settings.value.model == null) return fail(VoiceProblem.SETUP)
        if (!recorder.start(onLimit = ::stop)) return fail(VoiceProblem.MICROPHONE)
        show(VoicePhase.Recording(clock.millis()))
    }

    fun stop() {
        if (_state.value.phase !is VoicePhase.Recording) return
        val audio = recorder.stop() ?: return fail(VoiceProblem.NO_SPEECH)
        recording = audio
        transcribe(audio)
    }

    fun retry() {
        if (_state.value.busy) return
        recording?.let(::transcribe)
    }

    /** Stops whatever is happening and throws the recording away. Also dismisses a problem. */
    fun cancel() {
        if (_state.value.phase is VoicePhase.Recording) recorder.cancel()
        transcription?.cancel()
        recording = null
        show(VoicePhase.Idle)
    }

    fun permissionRefused() = fail(VoiceProblem.PERMISSION)

    fun transcriptUsed() = _state.update { it.copy(transcript = null) }

    /** The screen is going out of sight: the microphone must not stay on, and the words are kept. */
    fun onLeaving() = stop()

    override fun onCleared() {
        recorder.cancel()
    }

    private fun transcribe(audio: ByteArray) {
        val apiKey = keyVault.apiKey()
        val model = settings.settings.value.model
        if (apiKey == null || model == null) return fail(VoiceProblem.SETUP)
        show(VoicePhase.Transcribing)
        transcription = viewModelScope.launch {
            try {
                val text = gemini.generate(apiKey, Transcription.request(model, audio)).text.trim()
                recording = null
                if (text.isEmpty() || text.equals(Transcription.NO_SPEECH, ignoreCase = true)) {
                    fail(VoiceProblem.NO_SPEECH)
                } else {
                    _state.value = VoiceState(VoicePhase.Idle, transcript = text)
                }
            } catch (e: GeminiError) {
                show(VoicePhase.Failed(VoiceProblem.GEMINI, e.toSendError(), canRetry = true))
            }
        }
    }

    private fun fail(problem: VoiceProblem) = show(VoicePhase.Failed(problem))

    private fun show(phase: VoicePhase) = _state.update { it.copy(phase = phase) }
}
