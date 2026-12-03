package app.calorielog.settings

import app.calorielog.gemini.LookupRoute
import app.calorielog.gemini.LookupRouteStore
import kotlinx.coroutines.flow.StateFlow

enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    PORTUGUESE_BR("pt-BR"),
}

/** What the owner sets up once. The Gemini key is kept separately, in the [KeyVault]. */
data class Settings(
    val model: String? = null,
    val spreadsheetId: String? = null,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val lookupRoute: LookupRoute = LookupRoute.UNKNOWN,
    val googleAuthorized: Boolean = false,
)

interface SettingsStore : LookupRouteStore {
    val settings: StateFlow<Settings>

    fun update(change: (Settings) -> Settings)

    override var route: LookupRoute
        get() = settings.value.lookupRoute
        set(value) = update { it.copy(lookupRoute = value) }
}

/** Holds the Gemini API key. It never leaves the phone and is never written in the clear. */
interface KeyVault {
    fun apiKey(): String?

    fun setApiKey(value: String?)
}
