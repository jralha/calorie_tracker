package app.calorielog.update

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** The app's public releases on GitHub, read without signing in. */
class GitHubReleases(
    private val client: OkHttpClient,
    private val apiBase: HttpUrl = "https://api.github.com/".toHttpUrl(),
    private val repository: String = REPOSITORY,
) : ReleaseSource {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Asset(
        val name: String,
        val size: Long,
        @SerialName("browser_download_url") val url: String,
        val digest: String? = null,
    )

    @Serializable
    private data class LatestRelease(@SerialName("tag_name") val tag: String, val assets: List<Asset> = emptyList())

    override suspend fun latest(): Release = withContext(Dispatchers.IO) {
        val url = apiBase.newBuilder().addPathSegments("repos/$repository/releases/latest").build()
        val request = Request.Builder().url(url).header("Accept", "application/vnd.github+json").build()
        val body = open(request).use { response ->
            if (response.code == 404) throw UpdateException(UpdateProblem.NO_RELEASE)
            if (!response.isSuccessful) throw UpdateException(UpdateProblem.SERVER)
            network { response.body.string() }
        }
        val latest = try {
            json.decodeFromString<LatestRelease>(body)
        } catch (e: IllegalArgumentException) {
            throw UpdateException(UpdateProblem.SERVER, e)
        }
        val version = AppVersion.parse(latest.tag) ?: throw UpdateException(UpdateProblem.SERVER)
        val apk = latest.assets.firstOrNull { it.name.endsWith(".apk") } ?: throw UpdateException(UpdateProblem.NO_RELEASE)
        val sha256 = apk.digest?.takeIf { it.startsWith(SHA256_PREFIX) }?.removePrefix(SHA256_PREFIX)?.lowercase()
        Release(version, apk.url, apk.size, sha256)
    }

    override suspend fun download(release: Release, target: File, onProgress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val partial = File(target.path + ".part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var received = 0L
            open(Request.Builder().url(release.apkUrl).build()).use { response ->
                if (!response.isSuccessful) throw UpdateException(UpdateProblem.SERVER)
                storage { partial.outputStream() }.closing { output ->
                    val input = response.body.byteStream()
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = network { input.read(buffer) }
                        if (read < 0) break
                        storage { output.write(buffer, 0, read) }
                        digest.update(buffer, 0, read)
                        received += read
                        onProgress(received)
                    }
                }
            }
            val checksum = digest.digest().joinToString("") { "%02x".format(it) }
            if (received != release.size || (release.sha256 != null && release.sha256 != checksum)) {
                throw UpdateException(UpdateProblem.BAD_DOWNLOAD)
            }
            if (!partial.renameTo(target)) throw UpdateException(UpdateProblem.BAD_DOWNLOAD)
        } finally {
            partial.delete()
        }
    }

    private fun open(request: Request): Response = network { client.newCall(request).execute() }

    private inline fun <T> network(block: () -> T): T =
        try {
            block()
        } catch (e: IOException) {
            throw UpdateException(UpdateProblem.NO_NETWORK, e)
        }

    /** A full phone or an unwritable folder is not a connection problem. */
    private inline fun <T> storage(block: () -> T): T =
        try {
            block()
        } catch (e: IOException) {
            throw UpdateException(UpdateProblem.BAD_DOWNLOAD, e)
        }

    private inline fun OutputStream.closing(block: (OutputStream) -> Unit) {
        try {
            block(this)
        } catch (e: Throwable) {
            runCatching { close() }
            throw e
        }
        storage { close() }
    }

    companion object {
        const val REPOSITORY = "jralha/calorie_tracker"
        private const val SHA256_PREFIX = "sha256:"
        private const val BUFFER_BYTES = 64 * 1024
    }
}
