package app.calorielog.chat

import app.calorielog.core.LogRow
import app.calorielog.gemini.ToolCall
import app.calorielog.gemini.WebSource
import app.calorielog.sheets.LogFailure
import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.launch
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val t0: Instant = Instant.parse("2026-12-02T12:00:00Z")
    private var nextId = 0
    private val newId = { "id${++nextId}" }
    private val store by lazy { ConversationStore(folder.root, newId) }
    private val references by lazy { ReferenceStore(folder.root, newId) }

    private val plate = LogRow(LocalDate.of(2026, 12, 2), "prato 600g", 900.0, 58.0)

    private fun allEntryTypes(): List<Entry> = listOf(
        UserEntry("u1", t0, "600g", images = listOf("a.jpg"), notes = listOf("The owner logged 1 row."), unsent = true),
        ModelEntry(
            "m1", t0.plusSeconds(1), "Looks like rice.", """{"role":"model","parts":[{"text":"Looks like rice."}]}""",
            sources = listOf(WebSource("Maker", "https://example.com")),
            calls = listOf(ToolCall("c1", "propose_rows", """{"rows":[]}""")),
        ),
        ToolResultEntry("t1", t0.plusSeconds(2), listOf(ToolResultItem("c1", "propose_rows", """{"status":"shown_to_owner"}"""))),
        ProposalEntry("p1", t0.plusSeconds(3), listOf(plate), ProposalState.FAILED, failure = LogFailure.NO_NETWORK, baseline = 12),
    )

    @Test
    fun savesAndLoadsEveryEntryType() {
        val conversation = Conversation(
            "abc", ConversationKind.SAVED, "Nakayoshi", allEntryTypes(), pendingNotes = listOf("note"), updatedAt = t0,
        )
        store.save(conversation)
        assertEquals(conversation, ConversationStore(folder.root, newId).load("abc"))
    }

    @Test
    fun thereIsNoTemporaryChatAtFirst() {
        assertNull(store.temporary())
        assertTrue(store.listSaved().isEmpty())
    }

    @Test
    fun newTemporaryDiscardsTheOldOneAndItsFiles() {
        val old = store.newTemporary(t0)
        val image = store.addImage(ConversationStore.TEMPORARY_ID, byteArrayOf(1, 2), "jpg")
        store.save(old.copy(entries = allEntryTypes()))
        references.addText(RefScope.Of(ConversationStore.TEMPORARY_ID), "Menu", "text", t0)

        val fresh = store.newTemporary(t0.plusSeconds(60))

        assertEquals(ConversationStore.TEMPORARY_ID, fresh.id)
        assertEquals(ConversationKind.TEMPORARY, fresh.kind)
        assertTrue(store.temporary()!!.entries.isEmpty())
        assertTrue(references.list(RefScope.Of(ConversationStore.TEMPORARY_ID)).isEmpty())
        try {
            store.imageBytes(ConversationStore.TEMPORARY_ID, image)
            fail("the old image should be gone")
        } catch (e: Exception) {
            // expected
        }
    }

    @Test
    fun keepTemporaryMovesEntriesImagesAndReferences() {
        val temporary = store.newTemporary(t0)
        val image = store.addImage(ConversationStore.TEMPORARY_ID, byteArrayOf(9, 8, 7), "jpg")
        store.save(temporary.copy(entries = allEntryTypes()))
        references.addText(RefScope.Of(ConversationStore.TEMPORARY_ID), "Menu", "pratos", t0)

        val kept = store.keepTemporary("Nakayoshi", t0.plusSeconds(5))

        assertNull(store.temporary())
        assertNotEquals(ConversationStore.TEMPORARY_ID, kept.id)
        assertEquals(ConversationKind.SAVED, kept.kind)
        assertEquals("Nakayoshi", kept.name)
        assertEquals(allEntryTypes(), store.load(kept.id)!!.entries)
        assertArrayEquals(byteArrayOf(9, 8, 7), store.imageBytes(kept.id, image))
        assertEquals(listOf("Menu"), references.list(RefScope.Of(kept.id)).map { it.name })
        assertEquals(listOf(kept.id), store.listSaved().map { it.id })
    }

    @Test
    fun keepRejectsABlankNameAndKeepsTheChat() {
        store.newTemporary(t0)
        try {
            store.keepTemporary("  ", t0)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertEquals(ConversationStore.TEMPORARY_ID, store.temporary()!!.id)
    }

    @Test
    fun listSavedIsNewestFirstWithLastLoggedText() {
        val older = store.createSaved("Casa da Esfiha", t0)
        val newer = store.createSaved("Nakayoshi", t0.plusSeconds(10))
        store.save(
            newer.copy(
                entries = listOf(
                    ProposalEntry("p0", t0, listOf(plate.copy(description = "old", kcal = 1.0)), ProposalState.LOGGED),
                    ProposalEntry("p1", t0.plusSeconds(1), listOf(plate, plate.copy(description = "second")), ProposalState.LOGGED),
                    ProposalEntry("p2", t0.plusSeconds(2), listOf(plate.copy(description = "draft")), ProposalState.DRAFT),
                ),
            ),
        )
        references.addText(RefScope.Of(newer.id), "Menu", "pratos", t0)
        store.newTemporary(t0.plusSeconds(99))

        val list = store.listSaved()

        assertEquals(listOf("Nakayoshi", "Casa da Esfiha"), list.map { it.name })
        assertEquals("prato 600g, 900 kcal", list[0].lastLogged)
        assertTrue(list[0].hasReferences)
        assertNull(list[1].lastLogged)
        assertFalse(list[1].hasReferences)
        assertEquals(older.id, list[1].id)
    }

    @Test
    fun renameChangesTheName() {
        val saved = store.createSaved("Madero", t0)
        store.rename(saved.id, "Madero Steakhouse")
        assertEquals("Madero Steakhouse", store.load(saved.id)!!.name)
    }

    @Test
    fun deleteRemovesTheDirectory() {
        val saved = store.createSaved("Madero", t0)
        store.addImage(saved.id, byteArrayOf(1), "jpg")
        references.addText(RefScope.Of(saved.id), "Menu", "x", t0)

        store.delete(saved.id)

        assertNull(store.load(saved.id))
        assertTrue(store.listSaved().isEmpty())
        assertFalse(File(folder.root, "conversations/${saved.id}").exists())
    }

    @Test
    fun unreadableFileIsTreatedAsAbsent() {
        val saved = store.createSaved("Madero", t0)
        File(folder.root, "conversations/${saved.id}/conversation.json").writeText("{ this is not json")
        assertNull(store.load(saved.id))
        assertTrue(store.listSaved().isEmpty())
    }

    @Test
    fun createSavedRejectsABlankName() {
        try {
            store.createSaved(" ", t0)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun updateChangesTheStoredCopy() {
        val saved = store.createSaved("Madero", t0)

        val updated = store.update(saved.id) { it.copy(pendingNotes = listOf("note")) }

        assertEquals(listOf("note"), updated!!.pendingNotes)
        assertEquals(updated, store.load(saved.id))
        assertNull(store.update("nope") { it })
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun everyChangeIsAnnounced() = kotlinx.coroutines.test.runTest {
        val seen = mutableListOf<String>()
        val collector = launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { store.changes.collect { seen += it } }

        val saved = store.createSaved("Madero", t0)
        store.update(saved.id) { it.copy(name = "Madero 2") }
        store.newTemporary(t0)

        assertEquals(listOf(saved.id, saved.id, ConversationStore.TEMPORARY_ID), seen)
        collector.cancel()
    }

    @Test
    fun aTemporaryChatWithAnUnsettledCardIsKeptNotDiscarded() {
        for (state in listOf(ProposalState.FAILED, ProposalState.LOGGING)) {
            val temporary = store.newTemporary(t0)
            store.save(temporary.copy(entries = listOf(ProposalEntry("p1", t0, listOf(plate), state, baseline = 4))))

            val fresh = store.newTemporary(t0.plusSeconds(60))

            assertTrue(fresh.entries.isEmpty())
            val kept = store.listSaved().single()
            assertEquals("prato 600g", kept.name)
            assertTrue(kept.hasUnsettledCard)
            assertEquals(state, (store.load(kept.id)!!.entries.single() as ProposalEntry).state)
            store.delete(kept.id)
        }
    }

    @Test
    fun aSettledTemporaryChatIsStillDiscarded() {
        val temporary = store.newTemporary(t0)
        store.save(
            temporary.copy(
                entries = listOf(
                    ProposalEntry("p1", t0, listOf(plate), ProposalState.LOGGED),
                    ProposalEntry("p2", t0, listOf(plate), ProposalState.DRAFT),
                ),
            ),
        )

        store.newTemporary(t0.plusSeconds(60))

        assertTrue(store.listSaved().isEmpty())
    }

    @Test
    fun unsettledListsEveryConversationWithAFailedOrInFlightCard() {
        val fine = store.createSaved("Fine", t0)
        store.save(fine.copy(entries = listOf(ProposalEntry("p0", t0, listOf(plate), ProposalState.LOGGED))))
        val failed = store.createSaved("Nakayoshi", t0)
        store.save(failed.copy(entries = listOf(ProposalEntry("p1", t0, listOf(plate), ProposalState.FAILED))))
        val temporary = store.newTemporary(t0)
        store.save(temporary.copy(entries = listOf(ProposalEntry("p2", t0, listOf(plate.copy(description = "gelato")), ProposalState.LOGGING))))

        assertEquals(
            setOf(
                UnsettledConversation(failed.id, "Nakayoshi", "prato 600g"),
                UnsettledConversation(ConversationStore.TEMPORARY_ID, null, "gelato"),
            ),
            store.unsettled().toSet(),
        )
        assertFalse(store.listSaved().first { it.id == fine.id }.hasUnsettledCard)
        assertTrue(store.listSaved().first { it.id == failed.id }.hasUnsettledCard)
    }

    @Test
    fun idsThatAreNotPlainNamesAreNeverLoaded() {
        assertNull(store.load("../general"))
        assertNull(store.load(""))
    }
}
