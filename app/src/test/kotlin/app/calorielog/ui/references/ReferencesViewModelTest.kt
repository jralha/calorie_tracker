package app.calorielog.ui.references

import app.calorielog.chat.ConversationStore
import app.calorielog.chat.RefScope
import app.calorielog.chat.ReferenceKind
import app.calorielog.chat.ReferenceStore
import app.calorielog.settings.MutableClock
import app.calorielog.ui.MainDispatcherRule
import java.time.Instant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReferencesViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val clock = MutableClock(Instant.parse("2026-12-02T15:00:00Z"))
    private var nextId = 0
    private val newId = { "id${++nextId}" }
    private val conversations by lazy { ConversationStore(folder.root, newId) }
    private val references by lazy { ReferenceStore(folder.root, newId) }
    private val mb = 1024 * 1024

    private fun viewModel(conversationId: String?) = ReferencesViewModel(conversationId, references, conversations, clock)

    @Test
    fun openedFromStartShowsOnlyGeneral() {
        references.addText(RefScope.General, "My usual items", "Whey", clock.instant())

        val state = viewModel(null).state.value

        assertFalse(state.showsConversationSection)
        assertNull(state.conversationName)
        assertEquals(listOf("My usual items"), state.general.map { it.name })
        assertTrue(state.conversation.isEmpty())
    }

    @Test
    fun openedFromAConversationShowsBothSections() {
        val id = conversations.createSaved("Nakayoshi", clock.instant()).id
        references.addText(RefScope.General, "My usual items", "Whey", clock.instant())
        references.addText(RefScope.Of(id), "Menu", "pratos", clock.instant())

        val state = viewModel(id).state.value

        assertTrue(state.showsConversationSection)
        assertEquals("Nakayoshi", state.conversationName)
        assertFalse(state.isTemporary)
        assertEquals(listOf("My usual items"), state.general.map { it.name })
        assertEquals(listOf("Menu"), state.conversation.map { it.name })
    }

    @Test
    fun aTemporaryChatIsMarkedAsSuch() {
        conversations.newTemporary(clock.instant())
        val state = viewModel(ConversationStore.TEMPORARY_ID).state.value
        assertTrue(state.showsConversationSection)
        assertTrue(state.isTemporary)
    }

    @Test
    fun addTextAppearsInItsScopeOnly() {
        val id = conversations.createSaved("Nakayoshi", clock.instant()).id
        val viewModel = viewModel(id)

        viewModel.addText(RefScope.Of(id), "Menu", "pratos")

        assertEquals(listOf("Menu"), viewModel.state.value.conversation.map { it.name })
        assertTrue(viewModel.state.value.general.isEmpty())
        assertEquals(clock.instant(), viewModel.state.value.conversation.single().addedAt)
    }

    @Test
    fun photosAndPdfsAreStoredWithTheirKind() {
        val viewModel = viewModel(null)

        viewModel.addImages(RefScope.General, "Label", listOf(byteArrayOf(1), byteArrayOf(2)))
        viewModel.addPdf(RefScope.General, "Menu", byteArrayOf(7, 7))

        val (label, menu) = viewModel.state.value.general
        assertEquals(ReferenceKind.IMAGES, label.kind)
        assertEquals(listOf("image/jpeg", "image/jpeg"), label.files.map { it.mimeType })
        assertEquals(ReferenceKind.PDF, menu.kind)
        assertArrayEquals(byteArrayOf(7, 7), references.fileBytes(RefScope.General, menu.files.single().fileName))
    }

    @Test
    fun oversizeFileSetsAProblemAndAddsNothing() {
        val viewModel = viewModel(null)

        viewModel.addPdf(RefScope.General, "Menu", ByteArray(11 * mb))

        assertEquals(ReferenceProblem.TOO_LARGE, viewModel.state.value.problem)
        assertTrue(viewModel.state.value.general.isEmpty())

        viewModel.dismissProblem()
        assertNull(viewModel.state.value.problem)
    }

    @Test
    fun blankNameSetsAProblem() {
        val viewModel = viewModel(null)
        viewModel.addText(RefScope.General, " ", "text")
        assertEquals(ReferenceProblem.BLANK_NAME, viewModel.state.value.problem)

        viewModel.dismissProblem()
        viewModel.addText(RefScope.General, "Name", "  ")
        assertEquals(ReferenceProblem.EMPTY, viewModel.state.value.problem)
        assertTrue(viewModel.state.value.general.isEmpty())
    }

    @Test
    fun removeDeletesIt() {
        val viewModel = viewModel(null)
        viewModel.addText(RefScope.General, "Name", "text")
        val id = viewModel.state.value.general.single().id

        viewModel.remove(RefScope.General, id)

        assertTrue(viewModel.state.value.general.isEmpty())
        assertTrue(references.list(RefScope.General).isEmpty())
    }

    @Test
    fun renameAndReplaceTextPersist() {
        val viewModel = viewModel(null)
        viewModel.addText(RefScope.General, "Old", "old text")
        val id = viewModel.state.value.general.single().id

        viewModel.rename(RefScope.General, id, "New")
        viewModel.replaceText(RefScope.General, id, "new text")

        val stored = references.list(RefScope.General).single()
        assertEquals("New", stored.name)
        assertEquals("new text", stored.text)
        assertEquals(stored, viewModel.state.value.general.single())
    }

    @Test
    fun replacingAPdfKeepsTheReferenceAndSwapsTheFile() {
        val viewModel = viewModel(null)
        viewModel.addPdf(RefScope.General, "Menu", byteArrayOf(1))
        val before = viewModel.state.value.general.single()

        viewModel.replacePdf(RefScope.General, before.id, byteArrayOf(2, 2))

        val after = viewModel.state.value.general.single()
        assertEquals(before.id, after.id)
        assertEquals("Menu", after.name)
        assertArrayEquals(byteArrayOf(2, 2), references.fileBytes(RefScope.General, after.files.single().fileName))
    }

    @Test
    fun pickedPhotosWaitInTheViewModelForAName() {
        val viewModel = viewModel(null)

        viewModel.onImagesPicked(RefScope.General, replaceId = null, jpegs = listOf(byteArrayOf(1), byteArrayOf(2)))

        assertEquals(PendingReference(RefScope.General, ReferenceKind.IMAGES), viewModel.state.value.awaitingName)
        assertTrue(viewModel.state.value.general.isEmpty())

        viewModel.confirmPending("Label")

        assertNull(viewModel.state.value.awaitingName)
        val stored = viewModel.state.value.general.single()
        assertEquals("Label", stored.name)
        assertEquals(2, stored.files.size)
    }

    @Test
    fun aPickedPdfWaitsForANameAndCanBeCancelled() {
        val viewModel = viewModel(null)

        viewModel.onPdfPicked(RefScope.General, replaceId = null, bytes = byteArrayOf(7))
        assertEquals(PendingReference(RefScope.General, ReferenceKind.PDF), viewModel.state.value.awaitingName)
        viewModel.cancelPending()

        assertNull(viewModel.state.value.awaitingName)
        viewModel.confirmPending("Too late")
        assertTrue(viewModel.state.value.general.isEmpty())
    }

    @Test
    fun filesPickedAsAReplacementAreAppliedAtOnce() {
        val viewModel = viewModel(null)
        viewModel.addPdf(RefScope.General, "Menu", byteArrayOf(1))
        val id = viewModel.state.value.general.single().id

        viewModel.onPdfPicked(RefScope.General, replaceId = id, bytes = byteArrayOf(2, 2))

        assertNull(viewModel.state.value.awaitingName)
        val after = viewModel.state.value.general.single()
        assertArrayEquals(byteArrayOf(2, 2), references.fileBytes(RefScope.General, after.files.single().fileName))
    }

    @Test
    fun replacingPhotosWithOversizeOnesKeepsTheOldAndReportsIt() {
        val viewModel = viewModel(null)
        viewModel.addImages(RefScope.General, "Label", listOf(byteArrayOf(1)))
        val before = viewModel.state.value.general.single()

        viewModel.replaceImages(RefScope.General, before.id, listOf(ByteArray(6 * mb)))

        assertEquals(ReferenceProblem.TOO_LARGE, viewModel.state.value.problem)
        assertEquals(before, viewModel.state.value.general.single())
    }
}
