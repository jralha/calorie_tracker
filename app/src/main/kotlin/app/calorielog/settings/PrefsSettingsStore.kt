package app.calorielog.settings

import android.content.Context
import app.calorielog.gemini.LookupRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class PrefsSettingsStore(context: Context) : SettingsStore {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())

    override val settings: StateFlow<Settings> = state

    @Synchronized
    override fun update(change: (Settings) -> Settings) {
        val next = change(state.value)
        if (next == state.value) return
        prefs.edit()
            .putString(MODEL, next.model)
            .putString(SPREADSHEET_ID, next.spreadsheetId)
            .putString(LANGUAGE, next.language.name)
            .putString(LOOKUP_ROUTE, next.lookupRoute.name)
            .putBoolean(GOOGLE_AUTHORIZED, next.googleAuthorized)
            .apply()
        state.value = next
    }

    private fun read(): Settings = Settings(
        model = prefs.getString(MODEL, null),
        spreadsheetId = prefs.getString(SPREADSHEET_ID, null),
        language = prefs.getString(LANGUAGE, null)?.let { name -> AppLanguage.entries.firstOrNull { it.name == name } }
            ?: AppLanguage.SYSTEM,
        lookupRoute = prefs.getString(LOOKUP_ROUTE, null)?.let { name -> LookupRoute.entries.firstOrNull { it.name == name } }
            ?: LookupRoute.UNKNOWN,
        googleAuthorized = prefs.getBoolean(GOOGLE_AUTHORIZED, false),
    )

    private companion object {
        const val MODEL = "model"
        const val SPREADSHEET_ID = "spreadsheet_id"
        const val LANGUAGE = "language"
        const val LOOKUP_ROUTE = "lookup_route"
        const val GOOGLE_AUTHORIZED = "google_authorized"
    }
}
