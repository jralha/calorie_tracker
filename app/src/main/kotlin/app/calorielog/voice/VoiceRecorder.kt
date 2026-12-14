package app.calorielog.voice

/** Records one voice message at a time. */
interface VoiceRecorder {
    /** False when the microphone could not be opened. [onLimit] runs if the recording reaches its longest length. */
    fun start(onLimit: () -> Unit): Boolean

    /** Ends the recording and returns it, or null when nothing usable was recorded. */
    fun stop(): ByteArray?

    /** Ends the recording and throws it away. Safe to call when not recording. */
    fun cancel()
}
