package app.calorielog.chat

import java.io.File
import java.time.Instant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReferenceStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val t0: Instant = Instant.parse("2026-12-02T12:00:00Z")
    private var nextId = 0
    private val store by lazy { ReferenceStore(folder.root) { "r${++nextId}" } }
    private val nakayoshi = RefScope.Of("nakayoshi")
    private val mb = 1024 * 1024

    private inline fun <reified E : ReferenceError> expect(block: () -> Unit) {
        try {
            block()
            fail("expected ${E::class.simpleName}")
        } catch (e: ReferenceError) {
            assertTrue("was $e", e is E)
        }
    }

    private fun fileCount(): Int = folder.root.walkTopDown().count { it.isFile && it.name != "refs.json" }

    @Test
    fun textReferenceRoundTrips() {
        val added = store.addText(RefScope.General, "My usual items", "Whey 30 g = 120 kcal", t0)
        val listed = ReferenceStore(folder.root) { "x" }.list(RefScope.General).single()
        assertEquals(added, listed)
        assertEquals(ReferenceKind.TEXT, listed.kind)
        assertEquals("Whey 30 g = 120 kcal", listed.text)
        assertEquals(t0, listed.addedAt)
    }

    @Test
    fun generalAndConversationScopesAreSeparate() {
        store.addText(RefScope.General, "General note", "a", t0)
        store.addText(nakayoshi, "Menu", "b", t0)
        assertEquals(listOf("General note"), store.list(RefScope.General).map { it.name })
        assertEquals(listOf("Menu"), store.list(nakayoshi).map { it.name })
        assertTrue(store.list(RefScope.Of("other")).isEmpty())
    }

    @Test
    fun imagesAndPdfKeepTheirBytes() {
        val photos = store.addFiles(nakayoshi, "Menu photos", listOf("image/jpeg" to byteArrayOf(1, 2), "image/png" to byteArrayOf(3)), t0)
        val pdf = store.addFiles(nakayoshi, "Menu", listOf("application/pdf" to byteArrayOf(7, 7, 7)), t0)

        assertEquals(ReferenceKind.IMAGES, photos.kind)
        assertEquals(listOf("image/jpeg", "image/png"), photos.files.map { it.mimeType })
        assertArrayEquals(byteArrayOf(1, 2), store.fileBytes(nakayoshi, photos.files[0].fileName))
        assertEquals(ReferenceKind.PDF, pdf.kind)
        assertArrayEquals(byteArrayOf(7, 7, 7), store.fileBytes(nakayoshi, pdf.files.single().fileName))
    }

    @Test
    fun rejectsAnImageOver5Mb() {
        expect<ReferenceError.TooLarge> {
            store.addFiles(nakayoshi, "Menu", listOf("image/jpeg" to byteArrayOf(1), "image/jpeg" to ByteArray(5 * mb + 1)), t0)
        }
        assertTrue(store.list(nakayoshi).isEmpty())
        assertEquals(0, fileCount())
    }

    @Test
    fun rejectsAPdfOver10Mb() {
        expect<ReferenceError.TooLarge> { store.addFiles(nakayoshi, "Menu", listOf("application/pdf" to ByteArray(10 * mb + 1)), t0) }
        store.addFiles(nakayoshi, "Menu", listOf("application/pdf" to ByteArray(10 * mb)), t0)
    }

    @Test
    fun rejectsMoreThanSixImages() {
        expect<ReferenceError.TooLarge> { store.addFiles(nakayoshi, "Menu", List(7) { "image/jpeg" to byteArrayOf(1) }, t0) }
    }

    @Test
    fun rejectsAnUnsupportedType() {
        expect<ReferenceError.UnsupportedType> { store.addFiles(nakayoshi, "Menu", listOf("image/gif" to byteArrayOf(1)), t0) }
        expect<ReferenceError.UnsupportedType> {
            store.addFiles(nakayoshi, "Menu", listOf("image/jpeg" to byteArrayOf(1), "application/pdf" to byteArrayOf(1)), t0)
        }
        expect<ReferenceError.UnsupportedType> {
            store.addFiles(nakayoshi, "Menu", listOf("application/pdf" to byteArrayOf(1), "application/pdf" to byteArrayOf(1)), t0)
        }
    }

    @Test
    fun rejectsABlankNameOrNothingToStore() {
        expect<ReferenceError.BlankName> { store.addText(RefScope.General, "  ", "text", t0) }
        expect<ReferenceError.BlankName> { store.addFiles(nakayoshi, "", listOf("image/jpeg" to byteArrayOf(1)), t0) }
        expect<ReferenceError.Empty> { store.addText(RefScope.General, "Name", "   ", t0) }
        expect<ReferenceError.Empty> { store.addFiles(nakayoshi, "Name", emptyList(), t0) }
        val reference = store.addText(RefScope.General, "Name", "text", t0)
        expect<ReferenceError.BlankName> { store.rename(RefScope.General, reference.id, " ") }
    }

    @Test
    fun renameAndReplaceTextPersist() {
        val reference = store.addText(RefScope.General, "Old", "old text", t0)
        store.rename(RefScope.General, reference.id, "New")
        store.replaceText(RefScope.General, reference.id, "new text")
        val listed = store.list(RefScope.General).single()
        assertEquals("New", listed.name)
        assertEquals("new text", listed.text)
        assertEquals(reference.id, listed.id)
    }

    @Test
    fun replaceFilesDeletesTheOldFiles() {
        val reference = store.addFiles(nakayoshi, "Menu", listOf("image/jpeg" to byteArrayOf(1), "image/jpeg" to byteArrayOf(2)), t0)
        assertEquals(2, fileCount())

        store.replaceFiles(nakayoshi, reference.id, listOf("application/pdf" to byteArrayOf(5, 5)))

        val listed = store.list(nakayoshi).single()
        assertEquals(reference.id, listed.id)
        assertEquals("Menu", listed.name)
        assertEquals(ReferenceKind.PDF, listed.kind)
        assertArrayEquals(byteArrayOf(5, 5), store.fileBytes(nakayoshi, listed.files.single().fileName))
        assertEquals(1, fileCount())
    }

    @Test
    fun aRejectedReplacementLeavesTheReferenceUntouched() {
        val reference = store.addFiles(nakayoshi, "Menu", listOf("image/jpeg" to byteArrayOf(1)), t0)
        expect<ReferenceError.TooLarge> { store.replaceFiles(nakayoshi, reference.id, listOf("application/pdf" to ByteArray(10 * mb + 1))) }
        assertEquals(reference, store.list(nakayoshi).single())
        assertEquals(1, fileCount())
    }

    @Test
    fun removeDeletesItsFiles() {
        val keep = store.addFiles(nakayoshi, "Keep", listOf("image/jpeg" to byteArrayOf(1)), t0)
        val drop = store.addFiles(nakayoshi, "Drop", listOf("image/jpeg" to byteArrayOf(2)), t0)

        store.remove(nakayoshi, drop.id)

        assertEquals(listOf(keep), store.list(nakayoshi))
        assertEquals(1, fileCount())
    }

    @Test
    fun unreadableIndexIsTreatedAsEmpty() {
        store.addText(RefScope.General, "Name", "text", t0)
        File(folder.root, "general/refs.json").writeText("not json")
        assertTrue(store.list(RefScope.General).isEmpty())
    }
}
