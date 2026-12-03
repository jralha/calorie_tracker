package app.calorielog.chat

import java.io.File
import java.time.Instant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** References the agent can consult: general ones, and ones that belong to a single conversation. */
class ReferenceStore(private val root: File, private val newId: () -> String) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val listSerializer = ListSerializer(Reference.serializer())

    fun list(scope: RefScope): List<Reference> {
        val index = File(scopeDir(scope), StorageLayout.REFS_INDEX)
        if (!index.isFile) return emptyList()
        return runCatching { json.decodeFromString(listSerializer, index.readText()) }.getOrDefault(emptyList())
    }

    fun addText(scope: RefScope, name: String, text: String, now: Instant): Reference {
        if (name.isBlank()) throw ReferenceError.BlankName
        if (text.isBlank()) throw ReferenceError.Empty
        val reference = Reference(newId(), name.trim(), ReferenceKind.TEXT, text = text, addedAt = now)
        save(scope, list(scope) + reference)
        return reference
    }

    /** [files] are MIME type to bytes: up to six photos, or one PDF. */
    fun addFiles(scope: RefScope, name: String, files: List<Pair<String, ByteArray>>, now: Instant): Reference {
        if (name.isBlank()) throw ReferenceError.BlankName
        val kind = kindOf(files)
        val reference = Reference(newId(), name.trim(), kind, files = write(scope, files), addedAt = now)
        save(scope, list(scope) + reference)
        return reference
    }

    fun rename(scope: RefScope, id: String, name: String) {
        if (name.isBlank()) throw ReferenceError.BlankName
        update(scope, id) { it.copy(name = name.trim()) }
    }

    fun replaceText(scope: RefScope, id: String, text: String) {
        if (text.isBlank()) throw ReferenceError.Empty
        update(scope, id) {
            if (it.kind != ReferenceKind.TEXT) throw ReferenceError.UnsupportedType
            it.copy(text = text)
        }
    }

    fun replaceFiles(scope: RefScope, id: String, files: List<Pair<String, ByteArray>>) {
        val kind = kindOf(files)
        val old = list(scope).firstOrNull { it.id == id } ?: return
        val written = write(scope, files)
        update(scope, id) { it.copy(kind = kind, text = null, files = written) }
        delete(scope, old.files)
    }

    fun remove(scope: RefScope, id: String) {
        val references = list(scope)
        val target = references.firstOrNull { it.id == id } ?: return
        save(scope, references - target)
        delete(scope, target.files)
    }

    fun fileBytes(scope: RefScope, fileName: String): ByteArray =
        File(File(scopeDir(scope), StorageLayout.REFS_DIR), File(fileName).name).readBytes()

    /** Checks everything before anything is written, so a refused reference leaves no files behind. */
    private fun kindOf(files: List<Pair<String, ByteArray>>): ReferenceKind {
        if (files.isEmpty()) throw ReferenceError.Empty
        val types = files.map { it.first }
        return when {
            types.all { it in IMAGE_TYPES } -> {
                if (files.size > MAX_IMAGES || files.any { it.second.size > MAX_IMAGE_BYTES }) throw ReferenceError.TooLarge
                ReferenceKind.IMAGES
            }
            types == listOf(PDF_TYPE) -> {
                if (files.single().second.size > MAX_PDF_BYTES) throw ReferenceError.TooLarge
                ReferenceKind.PDF
            }
            else -> throw ReferenceError.UnsupportedType
        }
    }

    private fun write(scope: RefScope, files: List<Pair<String, ByteArray>>): List<RefFile> {
        val dir = File(scopeDir(scope), StorageLayout.REFS_DIR).apply { mkdirs() }
        return files.map { (mimeType, bytes) ->
            val fileName = "${newId()}.${EXTENSIONS.getValue(mimeType)}"
            File(dir, fileName).writeBytes(bytes)
            RefFile(fileName, mimeType)
        }
    }

    private fun delete(scope: RefScope, files: List<RefFile>) {
        val dir = File(scopeDir(scope), StorageLayout.REFS_DIR)
        files.forEach { File(dir, File(it.fileName).name).delete() }
    }

    private fun update(scope: RefScope, id: String, change: (Reference) -> Reference) {
        val references = list(scope)
        if (references.none { it.id == id }) return
        save(scope, references.map { if (it.id == id) change(it) else it })
    }

    private fun save(scope: RefScope, references: List<Reference>) {
        StorageLayout.writeAtomically(
            File(scopeDir(scope), StorageLayout.REFS_INDEX),
            json.encodeToString(listSerializer, references),
        )
    }

    private fun scopeDir(scope: RefScope): File = when (scope) {
        RefScope.General -> File(root, StorageLayout.GENERAL)
        is RefScope.Of -> requireNotNull(StorageLayout.conversationDir(root, scope.conversationId)) { "Bad conversation id" }
    }

    companion object {
        const val MAX_IMAGES = 6
        const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
        const val MAX_PDF_BYTES = 10 * 1024 * 1024
        const val PDF_TYPE = "application/pdf"
        val IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp")
        private val EXTENSIONS = mapOf(
            "image/jpeg" to "jpg", "image/png" to "png", "image/webp" to "webp", PDF_TYPE to "pdf",
        )
    }
}
