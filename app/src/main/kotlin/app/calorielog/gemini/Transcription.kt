package app.calorielog.gemini

/** Turns a voice recording into text with a plain request: no history, no functions, no search. */
object Transcription {
    const val MIME_TYPE = "audio/aac"

    /** What the model is told to answer when it hears no words. */
    const val NO_SPEECH = "[no speech]"

    private const val INSTRUCTIONS =
        "Write down exactly what is said in the recording, in the language it is spoken in (usually English or " +
            "Brazilian Portuguese, sometimes mixed). It is about food, so keep amounts and units as digits. " +
            "Do not translate, answer, summarise or add anything. If there are no words, reply with $NO_SPEECH."

    fun request(model: String, audio: ByteArray): GenerateRequest = GenerateRequest(
        model,
        INSTRUCTIONS,
        listOf(Turn.User(listOf(Part.Inline(MIME_TYPE, audio), Part.Text("Transcribe this recording.")))),
    )
}
