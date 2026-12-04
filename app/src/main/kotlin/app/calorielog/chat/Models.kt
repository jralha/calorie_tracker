@file:UseSerializers(InstantIsoSerializer::class)

package app.calorielog.chat

import app.calorielog.core.InstantIsoSerializer
import app.calorielog.core.LogRow
import app.calorielog.gemini.ToolCall
import app.calorielog.gemini.WebSource
import app.calorielog.sheets.LogFailure
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

@Serializable
enum class ProposalState { DRAFT, SUPERSEDED, LOGGING, LOGGED, FAILED }

@Serializable
data class ToolResultItem(val callId: String?, val name: String, val resultJson: String)

/** One thing in a conversation, in the order it happened. */
@Serializable
sealed interface Entry {
    val id: String
    val at: Instant
}

/** What the owner sent. [images] are file names in the conversation's image folder. */
@Serializable
@SerialName("user")
data class UserEntry(
    override val id: String,
    override val at: Instant,
    val text: String,
    val images: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val unsent: Boolean = false,
    /** The owner deleted this message; only its place in the history remains. */
    val deleted: Boolean = false,
    /** The owner deleted something that answered this message, so a missing reply is expected. */
    val replyDeleted: Boolean = false,
) : Entry

/** What the agent replied. [rawContentJson] is resent to the API unchanged. */
@Serializable
@SerialName("model")
data class ModelEntry(
    override val id: String,
    override val at: Instant,
    val text: String,
    val rawContentJson: String,
    val sources: List<WebSource> = emptyList(),
    val calls: List<ToolCall> = emptyList(),
) : Entry

/** The app's answers to the agent's function calls. Sent to the API, not shown. */
@Serializable
@SerialName("tool_result")
data class ToolResultEntry(
    override val id: String,
    override val at: Instant,
    val results: List<ToolResultItem>,
) : Entry

/**
 * A proposal card. Shown to the owner, never sent to the API.
 *
 * [unresolved] marks a failed card whose write may have reached the sheet. Such a card can only
 * be retried, never edited, so the same meal cannot end up in the sheet twice.
 */
@Serializable
@SerialName("proposal")
data class ProposalEntry(
    override val id: String,
    override val at: Instant,
    val rows: List<LogRow>,
    val state: ProposalState,
    val failure: LogFailure? = null,
    val baseline: Int? = null,
    val unresolved: Boolean = false,
    /** Google accepted a write for this card. It is never sent again; a retry only looks for it. */
    val acknowledged: Boolean = false,
) : Entry {
    /** Approved by the owner but not known to be in the sheet yet. */
    val isUnsettled: Boolean get() = state == ProposalState.LOGGING || state == ProposalState.FAILED
}

@Serializable
enum class ConversationKind { TEMPORARY, SAVED }

@Serializable
data class Conversation(
    val id: String,
    val kind: ConversationKind,
    val name: String?,
    val entries: List<Entry> = emptyList(),
    val pendingNotes: List<String> = emptyList(),
    val updatedAt: Instant,
)

data class ConversationSummary(
    val id: String,
    val name: String,
    val updatedAt: Instant,
    val lastLogged: String?,
    val hasReferences: Boolean,
    val hasUnsettledCard: Boolean = false,
)

/** A conversation holding a meal the owner approved that is not known to be in the sheet. */
data class UnsettledConversation(val id: String, val name: String?, val description: String)

sealed interface RefScope {
    data object General : RefScope
    data class Of(val conversationId: String) : RefScope
}

@Serializable
enum class ReferenceKind { TEXT, IMAGES, PDF }

@Serializable
data class RefFile(val fileName: String, val mimeType: String)

@Serializable
data class Reference(
    val id: String,
    val name: String,
    val kind: ReferenceKind,
    val text: String? = null,
    val files: List<RefFile> = emptyList(),
    val addedAt: Instant,
)

sealed class ReferenceError(message: String) : Exception(message) {
    object TooLarge : ReferenceError("The file is too large")
    object UnsupportedType : ReferenceError("This kind of file is not supported")
    object BlankName : ReferenceError("A reference needs a name")
    object Empty : ReferenceError("There is nothing to store")
}
