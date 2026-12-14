package app.calorielog.voice

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * Records speech as AAC, which Gemini accepts as it is. The file lives in the cache only while the
 * recording is being made.
 */
class AndroidVoiceRecorder(private val context: Context) : VoiceRecorder {
    private class Session(val recorder: MediaRecorder, val file: File) {
        var reachedLimit = false
    }

    private var session: Session? = null

    override fun start(onLimit: () -> Unit): Boolean {
        cancel()
        val file = File(context.cacheDir, "voice-${System.nanoTime()}.aac")
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        val next = Session(recorder, file)
        return try {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioSamplingRate(SAMPLE_RATE)
            recorder.setAudioEncodingBitRate(BIT_RATE)
            recorder.setMaxDuration(MAX_MILLIS)
            recorder.setOutputFile(file)
            recorder.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
                    next.reachedLimit = true
                    onLimit()
                }
            }
            recorder.prepare()
            recorder.start()
            session = next
            true
        } catch (e: Exception) {
            // Another app may hold the microphone.
            recorder.release()
            file.delete()
            false
        }
    }

    override fun stop(): ByteArray? {
        val current = session ?: return null
        session = null
        return try {
            val stopped = runCatching { current.recorder.stop() }.isSuccess
            // Stopping fails when nothing was captured. A recorder that already stopped itself at the
            // limit may also refuse, but its file is complete.
            if (stopped || current.reachedLimit) current.file.takeIf { it.length() > 0 }?.readBytes() else null
        } finally {
            current.recorder.release()
            current.file.delete()
        }
    }

    override fun cancel() {
        stop()
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val BIT_RATE = 32_000
        const val MAX_MILLIS = 120_000
    }
}
