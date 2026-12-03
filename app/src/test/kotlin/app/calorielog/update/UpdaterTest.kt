package app.calorielog.update

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class UpdaterTest {
    @get:Rule val folder = TemporaryFolder()

    private class FakeSource : ReleaseSource {
        var release = Release(AppVersion(0, 2, 0), "url", 100, null)
        var latestProblem: UpdateProblem? = null
        var downloadProblem: UpdateProblem? = null
        var gate: CompletableDeferred<Unit>? = null
        var checks = 0
        var downloads = 0

        override suspend fun latest(): Release {
            checks++
            latestProblem?.let { throw UpdateException(it) }
            return release
        }

        override suspend fun download(release: Release, target: File, onProgress: (Long) -> Unit) {
            downloads++
            onProgress(40)
            gate?.await()
            downloadProblem?.let { throw UpdateException(it) }
            target.writeText("apk")
        }
    }

    private val source = FakeSource()
    private val directory by lazy { File(folder.root, "updates") }

    private fun TestScope.updater(installed: String = "0.1.0") =
        Updater(source, installed, directory, TestScope(UnconfinedTestDispatcher(testScheduler)))

    @Test
    fun aNewerReleaseIsDownloadedAndOfferedForInstallation() = runTest {
        val updater = updater()

        updater.update()

        val ready = updater.state.value as UpdateState.Ready
        assertEquals(AppVersion(0, 2, 0), ready.version)
        assertEquals("apk", ready.file.readText())
        assertEquals(directory, ready.file.parentFile)
        assertTrue(ready.installRequested)
    }

    @Test
    fun theSameOrAnOlderReleaseIsNotDownloaded() = runTest {
        for (installed in listOf("0.2.0", "0.3.0")) {
            val updater = updater(installed)

            updater.update()

            assertEquals(UpdateState.UpToDate, updater.state.value)
        }
        assertEquals(0, source.downloads)
    }

    @Test
    fun progressIsShownAndASecondTapDoesNothingMeanwhile() = runTest {
        source.gate = CompletableDeferred()
        val updater = updater()

        updater.update()
        updater.update()

        assertEquals(UpdateState.Downloading(AppVersion(0, 2, 0), 40), updater.state.value)
        assertEquals(1, source.checks)
        source.gate!!.complete(Unit)
        assertTrue(updater.state.value is UpdateState.Ready)
    }

    @Test
    fun aProblemIsShownAndTryingAgainWorks() = runTest {
        source.latestProblem = UpdateProblem.NO_NETWORK
        val updater = updater()

        updater.update()
        assertEquals(UpdateState.Failed(UpdateProblem.NO_NETWORK), updater.state.value)

        source.latestProblem = null
        source.downloadProblem = UpdateProblem.BAD_DOWNLOAD
        updater.update()
        assertEquals(UpdateState.Failed(UpdateProblem.BAD_DOWNLOAD), updater.state.value)

        source.downloadProblem = null
        updater.update()
        assertTrue(updater.state.value is UpdateState.Ready)
    }

    @Test
    fun theInstallerIsAskedForOnceAndAgainOnlyOnRequest() = runTest {
        val updater = updater()
        updater.update()

        updater.installRequestHandled()
        assertFalse((updater.state.value as UpdateState.Ready).installRequested)

        updater.requestInstall()
        assertTrue((updater.state.value as UpdateState.Ready).installRequested)
        assertEquals(1, source.downloads)
    }

    @Test
    fun aDownloadThatHasSinceBeenClearedIsFetchedAgain() = runTest {
        val updater = updater()
        updater.update()
        updater.installRequestHandled()
        (updater.state.value as UpdateState.Ready).file.delete()

        updater.requestInstall()

        assertEquals(2, source.downloads)
        assertTrue((updater.state.value as UpdateState.Ready).file.exists())
    }

    @Test
    fun earlierDownloadsAreRemoved() = runTest {
        directory.mkdirs()
        val old = File(directory, "calorie-log-0.1.0.apk").apply { writeText("old") }

        updater().update()

        assertFalse(old.exists())
        assertEquals(1, directory.list()!!.size)
    }
}
