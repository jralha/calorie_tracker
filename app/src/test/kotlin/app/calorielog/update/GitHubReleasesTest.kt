package app.calorielog.update

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitHubReleasesTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var releases: GitHubReleases
    private val apk = "not really an apk".toByteArray()

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun reply(code: Int, body: String) = MockResponse.Builder().code(code).body(body).build()

    private fun releaseJson(tag: String = "v0.2.0", assets: String) = """{"tag_name":"$tag","assets":[$assets]}"""

    private fun asset(name: String, digest: String? = null) =
        """{"name":"$name","size":${apk.size},"browser_download_url":"${server.url("/files/$name")}"""" +
            (digest?.let { ""","digest":"$it"""" } ?: "") + "}"

    private fun release(size: Long = apk.size.toLong(), digest: String? = sha256(apk)) =
        Release(AppVersion(0, 2, 0), server.url("/files/app.apk").toString(), size, digest)

    private suspend fun problemOf(block: suspend () -> Unit): UpdateProblem {
        try {
            block()
        } catch (e: UpdateException) {
            return e.problem
        }
        fail("expected an UpdateException")
        throw IllegalStateException()
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        releases = GitHubReleases(OkHttpClient(), server.url("/"), "owner/repo")
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun readsTheLatestReleaseWithoutAnyCredentials() = runTest {
        server.enqueue(reply(200, releaseJson(assets = asset("notes.txt") + "," + asset("app.apk", "sha256:ABCDEF"))))

        val release = releases.latest()

        val request = server.takeRequest()
        assertEquals("/repos/owner/repo/releases/latest", request.url.encodedPath)
        assertNull(request.headers["Authorization"])
        assertEquals(AppVersion(0, 2, 0), release.version)
        assertEquals(server.url("/files/app.apk").toString(), release.apkUrl)
        assertEquals(apk.size.toLong(), release.size)
        assertEquals("abcdef", release.sha256)
    }

    @Test
    fun aRepositoryWithNoReleaseSaysSo() = runTest {
        server.enqueue(reply(404, """{"message":"Not Found"}"""))

        assertEquals(UpdateProblem.NO_RELEASE, problemOf { releases.latest() })
    }

    @Test
    fun aReleaseWithNoApkCountsAsNoRelease() = runTest {
        server.enqueue(reply(200, releaseJson(assets = asset("notes.txt"))))

        assertEquals(UpdateProblem.NO_RELEASE, problemOf { releases.latest() })
    }

    @Test
    fun aRefusalOrAnUnreadableAnswerIsAServerProblem() = runTest {
        server.enqueue(reply(403, """{"message":"rate limit"}"""))
        server.enqueue(reply(200, "<html>"))
        server.enqueue(reply(200, releaseJson(tag = "nightly", assets = asset("app.apk"))))

        repeat(3) { assertEquals(UpdateProblem.SERVER, problemOf { releases.latest() }) }
    }

    @Test
    fun anUnreachableServerIsANetworkProblem() = runTest {
        server.close()

        assertEquals(UpdateProblem.NO_NETWORK, problemOf { releases.latest() })
    }

    @Test
    fun downloadsTheFileAndReportsProgress() = runTest {
        server.enqueue(reply(200, String(apk)))
        val target = File(folder.root, "app.apk")
        val progress = mutableListOf<Long>()

        releases.download(release(), target) { progress += it }

        assertArrayEquals(apk, target.readBytes())
        assertEquals(apk.size.toLong(), progress.last())
        assertEquals(listOf("app.apk"), folder.root.list()!!.toList())
    }

    @Test
    fun aFileWithTheWrongChecksumIsThrownAway() = runTest {
        server.enqueue(reply(200, String(apk)))
        val target = File(folder.root, "app.apk")

        assertEquals(UpdateProblem.BAD_DOWNLOAD, problemOf { releases.download(release(digest = sha256("x".toByteArray())), target) {} })
        assertEquals(emptyList<String>(), folder.root.list()!!.toList())
    }

    @Test
    fun aFileOfTheWrongSizeIsThrownAwayEvenWithoutAChecksum() = runTest {
        server.enqueue(reply(200, String(apk)))
        val target = File(folder.root, "app.apk")

        assertEquals(UpdateProblem.BAD_DOWNLOAD, problemOf { releases.download(release(size = 999, digest = null), target) {} })
        assertFalse(target.exists())
    }

    @Test
    fun aMissingFileIsAServerProblem() = runTest {
        server.enqueue(reply(404, "gone"))

        assertEquals(UpdateProblem.SERVER, problemOf { releases.download(release(), File(folder.root, "app.apk")) {} })
    }

    @Test
    fun aFileThatCannotBeSavedIsABadDownload() = runTest {
        server.enqueue(reply(200, String(apk)))
        val target = File(File(folder.root, "missing-folder"), "app.apk")

        assertEquals(UpdateProblem.BAD_DOWNLOAD, problemOf { releases.download(release(), target) {} })
    }
}
