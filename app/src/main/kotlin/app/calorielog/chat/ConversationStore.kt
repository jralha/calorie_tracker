package app.calorielog.chat

import app.calorielog.core.HistoryDigest
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/**
 * Conversations kept as files on the phone. The temporary chat is the one with id [TEMPORARY_ID].
 *
 * Several parts of the app change a conversation: the screen showing it, and the writer that logs
 * its cards. They all go through [update], which works on the stored copy, and hear about each
 * other's changes through [changes].
 */
class ConversationStore(private val root: File, private val newId: () -> String) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 64)

    /** The id of each conversation as it is saved, renamed, kept or deleted. */
    val changes: SharedFlow<String> = _changes

    fun temporary(): Conversation? = load(TEMPORARY_ID)

    /**
     * Starts a fresh temporary chat. The old one is discarded with its photos and references,
     * unless it holds a meal that was approved but is not known to be in the sheet: that one is
     * kept as a saved conversation, so the meal cannot silently disappear.
     */
    @Synchronized
    fun newTemporary(now: Instant): Conversation {
        val old = temporary()
        val unsettled = old?.entries?.filterIsInstance<ProposalEntry>()?.firstOrNull { it.isUnsettled }
        if (old != null && unsettled != null) {
            keepTemporary(unsettled.rows.firstOrNull()?.description?.trim()?.take(MAX_KEPT_NAME).orEmpty().ifBlank { FALLBACK_NAME }, now)
        } else {
            StorageLayout.conversationDir(root, TEMPORARY_ID)?.deleteRecursively()
        }
        return Conversation(TEMPORARY_ID, ConversationKind.TEMPORARY, null, updatedAt = now).also(::save)
    }

    fun load(id: String): Conversation? {
        val file = StorageLayout.conversationDir(root, id)?.let { File(it, StorageLayout.CONVERSATION_FILE) } ?: return null
        if (!file.isFile) return null
        return runCatching { json.decodeFromString(Conversation.serializer(), file.readText()) }.getOrNull()
    }

    @Synchronized
    fun save(conversation: Conversation) {
        val dir = requireNotNull(StorageLayout.conversationDir(root, conversation.id)) { "Bad conversation id" }
        StorageLayout.writeAtomically(
            File(dir, StorageLayout.CONVERSATION_FILE),
            json.encodeToString(Conversation.serializer(), conversation),
        )
        _changes.tryEmit(conversation.id)
    }

    /** Applies [change] to the stored copy and saves it. Null when there is no such conversation. */
    @Synchronized
    fun update(id: String, change: (Conversation) -> Conversation): Conversation? {
        val current = load(id) ?: return null
        val next = change(current)
        if (next != current) save(next)
        return next
    }

    /** Saved conversations, newest first. */
    fun listSaved(): List<ConversationSummary> = saved().map(::summary).sortedByDescending { it.updatedAt }

    /** Every conversation, the temporary chat included, that holds a meal not known to be in the sheet. */
    fun unsettled(): List<UnsettledConversation> = (listOfNotNull(temporary()) + saved()).mapNotNull { conversation ->
        val card = conversation.entries.filterIsInstance<ProposalEntry>().firstOrNull { it.isUnsettled } ?: return@mapNotNull null
        UnsettledConversation(conversation.id, conversation.name, card.rows.firstOrNull()?.description?.trim().orEmpty())
    }

    fun createSaved(name: String, now: Instant): Conversation {
        require(name.isNotBlank()) { "A conversation needs a name" }
        return Conversation(newId(), ConversationKind.SAVED, name.trim(), updatedAt = now).also(::save)
    }

    /** Turns the temporary chat into a saved conversation, with its messages, photos and references. */
    @Synchronized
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
        _changes.tryEmit(TEMPORARY_ID)
        return temporary.copy(id = id, kind = ConversationKind.SAVED, name = name.trim(), updatedAt = now).also(::save)
    }

    fun rename(id: String, name: String) {
        require(name.isNotBlank()) { "A conversation needs a name" }
        update(id) { it.copy(name = name.trim()) }
    }

    /** Removes the conversation from the phone. This never touches the sheet. */
    @Synchronized
    fun delete(id: String) {
        StorageLayout.conversationDir(root, id)?.deleteRecursively()
        _changes.tryEmit(id)
    }

    /** Stores a photo sent in a conversation and returns its file name. */
    fun addImage(conversationId: String, bytes: ByteArray, extension: String): String {
        val dir = imagesDir(conversationId).apply { mkdirs() }
        val fileName = "${newId()}.${extension.filter { it.isLetterOrDigit() }.ifEmpty { "jpg" }}"
        File(dir, fileName).writeBytes(bytes)
        return fileName
    }

    fun deleteImage(conversationId: String, fileName: String) {
        File(imagesDir(conversationId), File(fileName).name).delete()
    }

    fun imageBytes(conversationId: String, fileName: String): ByteArray =
        File(imagesDir(conversationId), File(fileName).name).readBytes()

    private fun saved(): List<Conversation> =
        File(root, StorageLayout.CONVERSATIONS).listFiles().orEmpty()
            .filter { it.isDirectory && it.name != TEMPORARY_ID }
            .mapNotNull { load(it.name) }
            .filter { it.kind == ConversationKind.SAVED }

    private fun imagesDir(conversationId: String): File {
        val dir = requireNotNull(StorageLayout.conversationDir(root, conversationId)) { "Bad conversation id" }
        return File(dir, StorageLayout.IMAGES_DIR)
    }

    private fun summary(conversation: Conversation): ConversationSummary {
        val cards = conversation.entries.filterIsInstance<ProposalEntry>()
        val lastLogged = cards
            .lastOrNull { it.state == ProposalState.LOGGED }
            ?.rows?.firstOrNull()
            ?.let { "${it.description.trim()}, ${HistoryDigest.number(it.kcal)} kcal" }
        return ConversationSummary(
            id = conversation.id,
            name = conversation.name.orEmpty(),
            updatedAt = conversation.updatedAt,
            lastLogged = lastLogged,
            hasReferences = hasReferences(conversation.id),
            hasUnsettledCard = cards.any { it.isUnsettled },
        )
    }

    private fun hasReferences(id: String): Boolean {
        val index = StorageLayout.conversationDir(root, id)?.let { File(it, StorageLayout.REFS_INDEX) } ?: return false
        if (!index.isFile) return false
        return runCatching { (json.parseToJsonElement(index.readText()) as? JsonArray)?.isNotEmpty() }.getOrNull() == true
    }

    companion object {
        const val TEMPORARY_ID = "temporary"
        private const val MAX_KEPT_NAME = 40
        private const val FALLBACK_NAME = "Meal"
    }
}
