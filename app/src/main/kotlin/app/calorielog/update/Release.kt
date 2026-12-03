package app.calorielog.update

import java.io.File

/** A version as releases are tagged: three numbers, optionally written with a leading `v`. */
data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int =
        compareValuesBy(this, other, AppVersion::major, AppVersion::minor, AppVersion::patch)

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val PATTERN = Regex("""v?(\d{1,4})\.(\d{1,4})\.(\d{1,4})""")

        fun parse(text: String): AppVersion? {
            val (major, minor, patch) = PATTERN.matchEntire(text)?.destructured ?: return null
            return AppVersion(major.toInt(), minor.toInt(), patch.toInt())
        }
    }
}

/** A published version of the app and the APK that installs it. */
data class Release(val version: AppVersion, val apkUrl: String, val size: Long, val sha256: String?)

enum class UpdateProblem { NO_NETWORK, NO_RELEASE, SERVER, BAD_DOWNLOAD }

class UpdateException(val problem: UpdateProblem, cause: Throwable? = null) : Exception(problem.name, cause)

/** Where new versions come from. */
interface ReleaseSource {
    suspend fun latest(): Release

    /** Saves the APK to [target], which exists afterwards only if the whole file arrived intact. */
    suspend fun download(release: Release, target: File, onProgress: (Long) -> Unit)
}
