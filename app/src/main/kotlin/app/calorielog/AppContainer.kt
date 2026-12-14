package app.calorielog

import android.content.Context
import app.calorielog.chat.AgentSession
import app.calorielog.chat.CardWriter
import app.calorielog.chat.ConversationStore
import app.calorielog.chat.FileSource
import app.calorielog.chat.RefScope
import app.calorielog.chat.ReferenceStore
import app.calorielog.chat.RequestBuilder
import app.calorielog.gemini.GeminiApi
import app.calorielog.gemini.GeminiHttpApi
import app.calorielog.gemini.WebLookup
import app.calorielog.settings.AndroidKeyVault
import app.calorielog.settings.KeyVault
import app.calorielog.settings.PrefsSettingsStore
import app.calorielog.settings.SettingsStore
import app.calorielog.sheets.GoogleAuth
import app.calorielog.sheets.LogRepository
import app.calorielog.sheets.SheetLogger
import app.calorielog.sheets.SheetsApi
import app.calorielog.sheets.SheetsHttpApi
import app.calorielog.ui.analytics.AnalyticsChoices
import app.calorielog.update.GitHubReleases
import app.calorielog.update.Updater
import app.calorielog.voice.AndroidVoiceRecorder
import app.calorielog.voice.VoiceRecorder
import java.io.File
import java.time.Clock
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

/** Everything the screens need, built once for the app. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val http = OkHttpClient()
    private val newId: () -> String = { UUID.randomUUID().toString() }

    val clock: Clock = Clock.systemDefaultZone()
    val settings: SettingsStore = PrefsSettingsStore(appContext)
    val keyVault: KeyVault = AndroidKeyVault(appContext)
    val googleAuth = GoogleAuth(appContext)

    val conversations = ConversationStore(appContext.filesDir, newId)
    val references = ReferenceStore(appContext.filesDir, newId)

    val sheets: SheetsApi = SheetsHttpApi(http, googleAuth)
    val logRepository = LogRepository(sheets, settings, clock)

    /** Lives as long as the app, so a write the owner approved is not tied to any one screen. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val cardWriter = CardWriter(conversations, SheetLogger(sheets), settings, logRepository, appScope, clock)

    val gemini: GeminiApi = GeminiHttpApi(http)
    val webLookup = WebLookup(gemini, settings)

    private val fileSource = object : FileSource {
        override fun chatImage(conversationId: String, fileName: String): ByteArray =
            conversations.imageBytes(conversationId, fileName)

        override fun referenceFile(scope: RefScope, fileName: String): ByteArray = references.fileBytes(scope, fileName)
    }

    val agentSession = AgentSession(gemini, RequestBuilder(fileSource), webLookup, newId, clock)

    /** What the Analytics tab is showing, kept while the app is open. */
    val analyticsChoices = AnalyticsChoices()

    /** A recorder of its own for each conversation screen. */
    fun voiceRecorder(): VoiceRecorder = AndroidVoiceRecorder(appContext)

    val updater = Updater(
        GitHubReleases(http),
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName.orEmpty(),
        File(appContext.cacheDir, "updates"),
        appScope,
    )
}
