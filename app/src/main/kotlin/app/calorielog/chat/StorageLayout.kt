package app.calorielog.chat

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Where things live under the app's files folder. */
internal object StorageLayout {
    const val CONVERSATIONS = "conversations"
    const val GENERAL = "general"
    const val CONVERSATION_FILE = "conversation.json"
    const val REFS_INDEX = "refs.json"
    const val REFS_DIR = "refs"
    const val IMAGES_DIR = "images"

    private val SAFE_ID = Regex("""[A-Za-z0-9_-]+""")

    fun isSafeId(id: String): Boolean = SAFE_ID.matches(id)

    fun conversationDir(root: File, id: String): File? =
        if (isSafeId(id)) File(File(root, CONVERSATIONS), id) else null

    /** Writes through a temporary file so a crash never leaves a half-written file behind. */
    fun writeAtomically(target: File, text: String) {
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, target.name + ".tmp")
        temporary.writeText(text)
        try {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
