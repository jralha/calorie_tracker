package app.calorielog.ui.recurring

import app.calorielog.chat.ConversationStore
import app.calorielog.chat.RefScope
import app.calorielog.chat.ReferenceStore
import app.calorielog.settings.MutableClock
import app.calorielog.ui.MainDispatcherRule
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecurringViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val clock = MutableClock(Instant.parse("2026-12-02T15:00:00Z"))
    private var nextId = 0
    private val newId = { "id${++nextId}" }
    private val conversations by lazy { ConversationStore(folder.root, newId) }
    private val references by lazy { ReferenceStore(folder.root, newId) }

    private fun viewModel() = RecurringViewModel(conversations, clock)

    @Test
    fun listsSavedConversationsNewestFirst() {
        conversations.createSaved("Casa da Esfiha", clock.instant())
        clock.now = clock.now.plus(Duration.ofMinutes(5))
        conversations.createSaved("Nakayoshi", clock.instant())
        conversations.newTemporary(clock.instant())

        val viewModel = viewModel()
        viewModel.refresh()

        assertEquals(listOf("Nakayoshi", "Casa da Esfiha"), viewModel.items.value.map { it.name })
    }

    @Test
    fun createReturnsAnIdAndAppearsInTheList() {
        val viewModel = viewModel()

        val id = viewModel.create(" Madero ")

        assertNotNull(id)
        assertEquals(listOf("Madero"), viewModel.items.value.map { it.name })
        assertEquals("Madero", conversations.load(id!!)!!.name)
    }

    @Test
    fun createRejectsABlankName() {
        val viewModel = viewModel()
        assertNull(viewModel.create("   "))
        assertTrue(viewModel.items.value.isEmpty())
    }

    @Test
    fun renameChangesTheListedName() {
        val viewModel = viewModel()
        val id = viewModel.create("Madero")!!

        assertTrue(viewModel.rename(id, "Madero Steakhouse"))
        assertFalse(viewModel.rename(id, " "))

        assertEquals(listOf("Madero Steakhouse"), viewModel.items.value.map { it.name })
    }

    @Test
    fun deleteRemovesItAndItsReferences() {
        val viewModel = viewModel()
        val id = viewModel.create("Madero")!!
        references.addText(RefScope.Of(id), "Menu", "x", clock.instant())

        viewModel.delete(id)

        assertTrue(viewModel.items.value.isEmpty())
        assertNull(conversations.load(id))
        assertTrue(references.list(RefScope.Of(id)).isEmpty())
    }
}
