package app.calorielog.ui.references

import androidx.lifecycle.ViewModel
import app.calorielog.chat.ConversationKind
import app.calorielog.chat.ConversationStore
import app.calorielog.chat.RefScope
import app.calorielog.chat.Reference
import app.calorielog.chat.ReferenceError
import app.calorielog.chat.ReferenceKind
import app.calorielog.chat.ReferenceStore
import java.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class ReferenceProblem { TOO_LARGE, UNSUPPORTED_TYPE, BLANK_NAME, EMPTY }

data class ReferencesState(
    val general: List<Reference> = emptyList(),
    val conversation: List<Reference> = emptyList(),
    val conversationName: String? = null,
    val showsConversationSection: Boolean = false,
    val isTemporary: Boolean = false,
    val problem: ReferenceProblem? = null,
    /** Files have been picked for a new reference and only its name is still missing. */
    val awaitingName: PendingReference? = null,
)

data class PendingReference(val scope: RefScope, val kind: ReferenceKind)

/**
 * General references, and, when opened from a conversation, that conversation's own.
 * [conversationId] is null when opened from the start screen.
 */
class ReferencesViewModel(
    private val conversationId: String?,
    private val references: ReferenceStore,
    conversations: ConversationStore,
    private val clock: Clock,
) : ViewModel() {
    private val conversation = conversationId?.let(conversations::load)

    private val _state = MutableStateFlow(
        ReferencesState(
            conversationName = conversation?.name,
            showsConversationSection = conversation != null,
            isTemporary = conversation?.kind == ConversationKind.TEMPORARY,
        ),
    )
    val state: StateFlow<ReferencesState> = _state

    /** The scope of the conversation this screen was opened from, if any. */
    val conversationScope: RefScope? = conversation?.let { RefScope.Of(it.id) }

    init {
        reload()
    }

    fun addText(scope: RefScope, name: String, text: String) = attempt { references.addText(scope, name, text, clock.instant()) }

    fun addImages(scope: RefScope, name: String, jpegs: List<ByteArray>) =
        attempt { references.addFiles(scope, name, jpegs.map { JPEG to it }, clock.instant()) }

    fun addPdf(scope: RefScope, name: String, bytes: ByteArray) =
        attempt { references.addFiles(scope, name, listOf(ReferenceStore.PDF_TYPE to bytes), clock.instant()) }

    fun rename(scope: RefScope, id: String, name: String) = attempt { references.rename(scope, id, name) }

    fun replaceText(scope: RefScope, id: String, text: String) = attempt { references.replaceText(scope, id, text) }

    fun replaceImages(scope: RefScope, id: String, jpegs: List<ByteArray>) =
        attempt { references.replaceFiles(scope, id, jpegs.map { JPEG to it }) }

    fun replacePdf(scope: RefScope, id: String, bytes: ByteArray) =
        attempt { references.replaceFiles(scope, id, listOf(ReferenceStore.PDF_TYPE to bytes)) }

    fun remove(scope: RefScope, id: String) = attempt { references.remove(scope, id) }

    /**
     * Photos came back from the camera or gallery. A replacement is applied at once. For a new
     * reference they wait here, not on the screen, so a rotation while naming it does not lose them.
     */
    fun onImagesPicked(scope: RefScope, replaceId: String?, jpegs: List<ByteArray>) {
        if (jpegs.isEmpty()) return
        if (replaceId != null) replaceImages(scope, replaceId, jpegs) else hold(scope, ReferenceKind.IMAGES, jpegs.map { JPEG to it })
    }

    fun onPdfPicked(scope: RefScope, replaceId: String?, bytes: ByteArray) {
        if (replaceId != null) replacePdf(scope, replaceId, bytes) else hold(scope, ReferenceKind.PDF, listOf(ReferenceStore.PDF_TYPE to bytes))
    }

    fun confirmPending(name: String) {
        val pending = _state.value.awaitingName ?: return
        val files = pendingFiles
        cancelPending()
        attempt { references.addFiles(pending.scope, name, files, clock.instant()) }
    }

    fun cancelPending() {
        pendingFiles = emptyList()
        _state.update { it.copy(awaitingName = null) }
    }

    private var pendingFiles: List<Pair<String, ByteArray>> = emptyList()

    private fun hold(scope: RefScope, kind: ReferenceKind, files: List<Pair<String, ByteArray>>) {
        pendingFiles = files
        _state.update { it.copy(awaitingName = PendingReference(scope, kind)) }
    }

    fun dismissProblem() {
        _state.update { it.copy(problem = null) }
    }

    private fun attempt(change: () -> Unit) {
        val problem = try {
            change()
            null
        } catch (e: ReferenceError) {
            when (e) {
                ReferenceError.TooLarge -> ReferenceProblem.TOO_LARGE
                ReferenceError.UnsupportedType -> ReferenceProblem.UNSUPPORTED_TYPE
                ReferenceError.BlankName -> ReferenceProblem.BLANK_NAME
                ReferenceError.Empty -> ReferenceProblem.EMPTY
            }
        }
        reload()
        _state.update { it.copy(problem = problem) }
    }

    private fun reload() {
        _state.update {
            it.copy(
                general = references.list(RefScope.General),
                conversation = conversationScope?.let(references::list).orEmpty(),
            )
        }
    }

    private companion object {
        const val JPEG = "image/jpeg"
    }
}
