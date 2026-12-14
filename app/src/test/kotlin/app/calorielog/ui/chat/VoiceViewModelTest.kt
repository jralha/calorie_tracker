package app.calorielog.ui.chat

import app.calorielog.chat.SendError
import app.calorielog.gemini.FakeGeminiApi
import app.calorielog.gemini.GeminiError
import app.calorielog.gemini.Part
import app.calorielog.gemini.Transcription
import app.calorielog.gemini.Turn
import app.calorielog.settings.InMemoryKeyVault
import app.calorielog.settings.InMemorySettings
import app.calorielog.settings.MutableClock
import app.calorielog.settings.Settings
import app.calorielog.ui.MainDispatcherRule
import app.calorielog.voice.VoiceRecorder
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VoiceViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private class FakeRecorder : VoiceRecorder {
        var canStart = true
        var audio: ByteArray? = byteArrayOf(1, 2, 3)
        var recording = false
        var starts = 0
        var cancels = 0
        var limit: (() -> Unit)? = null

        override fun start(onLimit: () -> Unit): Boolean {
            starts++
            limit = onLimit
            recording = canStart
            return canStart
        }

        override fun stop(): ByteArray? {
            recording = false
            return audio
        }

        override fun cancel() {
            cancels++
            recording = false
        }
    }

    private val recorder = FakeRecorder()
    private val gemini = FakeGeminiApi()
    private val settings = InMemorySettings(Settings(model = "gemini-4-hydrogen"))
    private val keyVault = InMemoryKeyVault("K")
    private val clock = MutableClock(Instant.parse("2026-12-13T15:00:00Z"), ZoneOffset.UTC)

    private fun viewModel() = VoiceViewModel(recorder, gemini, settings, keyVault, clock)

    private fun recordAndStop(viewModel: VoiceViewModel) {
        viewModel.start()
        viewModel.stop()
    }

    @Test
    fun recordingIsSentToTheChosenModelAsAudioAndComesBackAsText() {
        gemini.enqueue(FakeGeminiApi.text(" 600g de arroz e feijão \n"))
        val viewModel = viewModel()

        viewModel.start()
        assertEquals(VoicePhase.Recording(clock.millis()), viewModel.state.value.phase)
        viewModel.stop()

        assertEquals(VoicePhase.Idle, viewModel.state.value.phase)
        assertEquals("600g de arroz e feijão", viewModel.state.value.transcript)
        val request = gemini.requests.single()
        assertEquals("gemini-4-hydrogen", request.model)
        assertTrue(request.functions.isEmpty())
        val audio = (request.turns.single() as Turn.User).parts.filterIsInstance<Part.Inline>().single()
        assertEquals("audio/aac", audio.mimeType)
        assertArrayEquals(byteArrayOf(1, 2, 3), audio.bytes)
        assertEquals(listOf("K"), gemini.keys)
    }

    @Test
    fun theTranscriptIsHandedOverOnce() {
        gemini.enqueue(FakeGeminiApi.text("rice"))
        val viewModel = viewModel()
        recordAndStop(viewModel)

        viewModel.transcriptUsed()

        assertNull(viewModel.state.value.transcript)
    }

    @Test
    fun withoutAKeyOrModelNothingIsRecorded() {
        keyVault.setApiKey(null)
        val viewModel = viewModel()

        viewModel.start()

        assertEquals(VoicePhase.Failed(VoiceProblem.SETUP), viewModel.state.value.phase)
        assertEquals(0, recorder.starts)
    }

    @Test
    fun aRefusedPermissionAndABusyMicrophoneAreReported() {
        val viewModel = viewModel()
        viewModel.permissionRefused()
        assertEquals(VoicePhase.Failed(VoiceProblem.PERMISSION), viewModel.state.value.phase)

        recorder.canStart = false
        viewModel.start()
        assertEquals(VoicePhase.Failed(VoiceProblem.MICROPHONE), viewModel.state.value.phase)
    }

    @Test
    fun silenceAddsNothing() {
        gemini.enqueue(FakeGeminiApi.text(Transcription.NO_SPEECH))
        val viewModel = viewModel()

        recordAndStop(viewModel)

        assertEquals(VoicePhase.Failed(VoiceProblem.NO_SPEECH), viewModel.state.value.phase)
        assertNull(viewModel.state.value.transcript)
    }

    @Test
    fun aRecordingTooShortToSaveIsNotSent() {
        recorder.audio = null
        val viewModel = viewModel()

        recordAndStop(viewModel)

        assertEquals(VoicePhase.Failed(VoiceProblem.NO_SPEECH), viewModel.state.value.phase)
        assertTrue(gemini.requests.isEmpty())
    }

    @Test
    fun aFailedTranscriptionKeepsTheRecordingForAnotherTry() {
        gemini.enqueue(GeminiError.NoNetwork)
        gemini.enqueue(FakeGeminiApi.text("rice"))
        val viewModel = viewModel()
        recordAndStop(viewModel)
        assertEquals(VoicePhase.Failed(VoiceProblem.GEMINI, SendError.NO_NETWORK, canRetry = true), viewModel.state.value.phase)

        viewModel.retry()

        assertEquals("rice", viewModel.state.value.transcript)
        assertEquals(1, recorder.starts)
    }

    @Test
    fun cancellingThrowsTheRecordingAway() {
        val viewModel = viewModel()
        viewModel.start()

        viewModel.cancel()

        assertEquals(VoicePhase.Idle, viewModel.state.value.phase)
        assertEquals(1, recorder.cancels)
        assertTrue(gemini.requests.isEmpty())
    }

    @Test
    fun reachingTheTimeLimitSendsWhatWasRecorded() {
        gemini.enqueue(FakeGeminiApi.text("rice"))
        val viewModel = viewModel()
        viewModel.start()

        recorder.limit!!.invoke()

        assertEquals("rice", viewModel.state.value.transcript)
    }

    @Test
    fun leavingTheScreenStopsTheMicrophoneAndKeepsTheWords() {
        gemini.enqueue(FakeGeminiApi.text("rice"))
        val viewModel = viewModel()
        viewModel.start()

        viewModel.onLeaving()

        assertEquals(false, recorder.recording)
        assertEquals("rice", viewModel.state.value.transcript)
    }

    @Test
    fun aSecondTapWhileRecordingDoesNotStartAgain() {
        val viewModel = viewModel()
        viewModel.start()

        viewModel.start()

        assertEquals(1, recorder.starts)
    }

    @Test
    fun aTranscriptIsAddedAfterWhatWasAlreadyTyped() {
        assertEquals("rice", appendTranscript("", "rice"))
        assertEquals("200g of rice", appendTranscript("200g of ", "rice"))
    }
}
