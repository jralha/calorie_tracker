package app.calorielog.chat

import app.calorielog.core.HistoryDigest
import java.io.File
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/** Conversations kept as files on the phone. The temporary chat is the one with id [TEMPORARY_ID]. */
class ConversationStore(private val root: File, private val newId: () -> String) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun temporary(): Conversation? = load(TEMPORARY_ID)

    /** Starts a fresh temporary chat, discarding any existing one with its photos and references. */
    fun newTemporary(now: Instant): Conversation {
        StorageLayout.conversationDir(root, TEMPORARY_ID)?.deleteRecursively()
        return Conversation(TEMPORARY_ID, ConversationKind.TEMPORARY, null, updatedAt = now).also(::save)
    }

    fun load(id: String): Conversation? {
        val file = StorageLayout.conversationDir(root, id)?.let { File(it, StorageLayout.CONVERSATION_FILE) } ?: return null
        if (!file.isFile) return null
        return runCatching { json.decodeFromString(Conversation.serializer(), file.readText()) }.getOrNull()
    }

    fun save(conversation: Conversation) {
        val dir = requireNotNull(StorageLayout.conversationDir(root, conversation.id)) { "Bad conversation id" }
        StorageLayout.writeAtomically(
            File(dir, StorageLayout.CONVERSATION_FILE),
            json.encodeToString(Conversation.serializer(), conversation),
        )
    }

    /** Saved conversations, newest first. */
    fun listSaved(): List<ConversationSummary> =
        File(root, StorageLayout.CONVERSATIONS).listFiles().orEmpty()
            .filter { it.isDirectory && it.name != TEMPORARY_ID }
            .mapNotNull { load(it.name) }
            .filter { it.kind == ConversationKind.SAVED }
            .map(::summary)
            .sortedByDescending { it.updatedAt }

    fun createSaved(name: String, now: Instant): Conversation {
        require(name.isNotBlank()) { "A conversation needs a name" }
        return Conversation(newId(), ConversationKind.SAVED, name.trim(), updatedAt = now).also(::save)
    }

    /** Turns the temporary chat into a saved conversation, with its messages, photos and references. */
    fun keepTemporary(name: String, now: Instant): Conversation {
        require(name.isNotBlank()) { "A conversation needs a name" }
        val temporary = checkNotNull(temporary()) { "There is no temporary chat to keep" }
        val id = newId()
        val from = checkNotNull(StorageLayout.conversationDir(root, TEMPORARY_ID))
        val to = requireNotNull(StorageLayout.conversationDir(root, id)) { "Bad conversation id" }
        if (!from.renameTo(to)) {
            from.copyRecursively(to, overwrite = true)
            from.deleteRecursively()
        }
        return temporary.copy(id = id, kind = ConversationKind.SAVED, name = name.trim(), updatedAt = now).also(::save)
    }

    fun rename(id: String, name: String) {
        require(name.isNotBlank()) { "A conversation needs a name" }
        load(id)?.let { save(it.copy(name = name.trim())) }
    }

    /** Removes the conversation from the phone. This never touches the sheet. */
    fun delete(id: String) {
        StorageLayout.conversationDir(root, id)?.deleteRecursively()
    }

    /** Stores a photo sent in a conversation and returns its file name. */
    fun addImage(conversationId: String, bytes: ByteArray, extension: String): String {
        val dir = imagesDir(conversationId).apply { mkdirs() }
        val fileName = "${newId()}.${extension.filter { it.isLetterOrDigit() }.ifEmpty { "jpg" }}"
        File(dir, fileName).writeBytes(bytes)
        return fileName
    }

    fun imageBytes(conversationId: String, fileName: String): ByteArray =
        File(imagesDir(conversationId), File(fileName).name).readBytes()

    private fun imagesDir(conversationId: String): File {
        val dir = requireNotNull(StorageLayout.conversationDir(root, conversationId)) { "Bad conversation id" }
        return File(dir, StorageLayout.IMAGES_DIR)
    }

    private fun summary(conversation: Conversation): ConversationSummary {
        val lastLogged = conversation.entries
            .filterIsInstance<ProposalEntry>()
            .lastOrNull { it.state == ProposalState.LOGGED }
            ?.rows?.firstOrNull()
            ?.let { "${it.description.trim()}, ${HistoryDigest.number(it.kcal)} kcal" }
        return ConversationSummary(
            id = conversation.id,
            name = conversation.name.orEmpty(),
            updatedAt = conversation.updatedAt,
            lastLogged = lastLogged,
            hasReferences = hasReferences(conversation.id),
        )
    }

    private fun hasReferences(id: String): Boolean {
        val index = StorageLayout.conversationDir(root, id)?.let { File(it, StorageLayout.REFS_INDEX) } ?: return false
        if (!index.isFile) return false
        return runCatching { (json.parseToJsonElement(index.readText()) as? JsonArray)?.isNotEmpty() }.getOrNull() == true
    }

    companion object {
        const val TEMPORARY_ID = "temporary"
    }
}
