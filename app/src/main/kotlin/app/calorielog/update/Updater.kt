package app.calorielog.update

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Downloading(val version: AppVersion, val percent: Int) : UpdateState

    /** [installRequested] is true until the screen has handed the file to Android's installer. */
    data class Ready(val version: AppVersion, val file: File, val installRequested: Boolean) : UpdateState
    data class Failed(val problem: UpdateProblem) : UpdateState
}

/**
 * Finds the latest release and downloads it. It lives as long as the app, so leaving Settings does
 * not abandon a download.
 */
class Updater(
    private val source: ReleaseSource,
    val installedVersion: String,
    private val directory: File,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutableState.asStateFlow()

    fun update() {
        val current = mutableState.value
        if (current is UpdateState.Checking || current is UpdateState.Downloading) return
        mutableState.value = UpdateState.Checking
        scope.launch {
            mutableState.value = try {
                fetchLatest()
            } catch (e: UpdateException) {
                UpdateState.Failed(e.problem)
            }
        }
    }

    fun requestInstall() {
        val ready = mutableState.value as? UpdateState.Ready ?: return
        // Android may clear the cache at any time.
        if (ready.file.exists()) mutableState.value = ready.copy(installRequested = true) else update()
    }

    fun installRequestHandled() {
        mutableState.update { if (it is UpdateState.Ready) it.copy(installRequested = false) else it }
    }

    private suspend fun fetchLatest(): UpdateState {
        val release = source.latest()
        val installed = AppVersion.parse(installedVersion)
        if (installed != null && release.version <= installed) return UpdateState.UpToDate

        directory.deleteRecursively()
        directory.mkdirs()
        val target = File(directory, "calorie-log-${release.version}.apk")
        mutableState.value = UpdateState.Downloading(release.version, 0)
        source.download(release, target) { received ->
            val percent = if (release.size > 0) (received * 100 / release.size).toInt().coerceIn(0, 100) else 0
            mutableState.value = UpdateState.Downloading(release.version, percent)
        }
        return UpdateState.Ready(release.version, target, installRequested = true)
    }
}
