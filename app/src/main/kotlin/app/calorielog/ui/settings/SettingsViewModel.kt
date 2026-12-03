package app.calorielog.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.calorielog.core.SpreadsheetLink
import app.calorielog.gemini.GeminiApi
import app.calorielog.gemini.GeminiError
import app.calorielog.gemini.LookupRoute
import app.calorielog.gemini.ModelInfo
import app.calorielog.gemini.WebLookup
import app.calorielog.settings.AppLanguage
import app.calorielog.settings.KeyVault
import app.calorielog.settings.SettingsStore
import app.calorielog.sheets.LogRepository
import app.calorielog.sheets.SheetError
import app.calorielog.sheets.SheetsApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class KeyStatus { NONE, CHECKING, OK, BAD_KEY, NO_NETWORK, OTHER }

enum class SheetStatus {
    NONE, CHECKING, OK, BAD_LINK, NOT_FOUND, NO_ACCESS, NO_LOG_TAB, UNEXPECTED_HEADERS, SIGN_IN_NEEDED, NO_NETWORK, ERROR,
}

data class SettingsState(
    val hasKey: Boolean = false,
    val keyStatus: KeyStatus = KeyStatus.NONE,
    val models: List<ModelInfo> = emptyList(),
    val model: String? = null,
    val lookupRoute: LookupRoute = LookupRoute.UNKNOWN,
    val checkingLookup: Boolean = false,
    val googleAuthorized: Boolean = false,
    val signInFailed: Boolean = false,
    val sheetStatus: SheetStatus = SheetStatus.NONE,
    val language: AppLanguage = AppLanguage.SYSTEM,
)

class SettingsViewModel(
    private val settings: SettingsStore,
    private val keyVault: KeyVault,
    private val gemini: GeminiApi,
    private val webLookup: WebLookup,
    private val sheets: SheetsApi,
    private val logRepository: LogRepository,
    private val applyLanguage: (AppLanguage) -> Unit,
) : ViewModel() {
    private val _state = MutableStateFlow(
        SettingsState(
            hasKey = keyVault.apiKey() != null,
            keyStatus = if (keyVault.apiKey() != null) KeyStatus.OK else KeyStatus.NONE,
            sheetStatus = if (settings.settings.value.spreadsheetId != null) SheetStatus.OK else SheetStatus.NONE,
        ),
    )
    val state: StateFlow<SettingsState> = _state

    init {
        viewModelScope.launch {
            settings.settings.collect { saved ->
                _state.update {
                    it.copy(
                        model = saved.model,
                        lookupRoute = saved.lookupRoute,
                        googleAuthorized = saved.googleAuthorized,
                        language = saved.language,
                    )
                }
            }
        }
        // With a key already saved, fetch the model list so the owner can switch models.
        keyVault.apiKey()?.let { key ->
            viewModelScope.launch {
                runCatching { gemini.listModels(key) }.getOrNull()?.let { models -> _state.update { it.copy(models = models) } }
            }
        }
    }

    /** Checks the key by listing its models. A key that cannot be checked is not stored. */
    fun saveKey(key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        _state.update { it.copy(keyStatus = KeyStatus.CHECKING) }
        viewModelScope.launch {
            val models = try {
                gemini.listModels(trimmed)
            } catch (e: GeminiError) {
                val status = when (e) {
                    GeminiError.BadKey, GeminiError.NoAccess -> KeyStatus.BAD_KEY
                    GeminiError.NoNetwork -> KeyStatus.NO_NETWORK
                    else -> KeyStatus.OTHER
                }
                _state.update { it.copy(keyStatus = status) }
                return@launch
            }
            if (models.isEmpty()) {
                _state.update { it.copy(keyStatus = KeyStatus.OTHER) }
                return@launch
            }
            keyVault.setApiKey(trimmed)
            val current = settings.settings.value.model
            val chosen = current?.takeIf { id -> models.any { it.id == id } }
                ?: MODEL_PREFERENCE.firstOrNull { preferred -> models.any { it.id == preferred } }
                ?: models.first().id
            settings.update { it.copy(model = chosen) }
            _state.update { it.copy(hasKey = true, keyStatus = KeyStatus.OK, models = models) }
            detectLookup()
        }
    }

    fun chooseModel(id: String) {
        settings.update { it.copy(model = id) }
        viewModelScope.launch { detectLookup() }
    }

    fun checkLookupAgain() {
        viewModelScope.launch { detectLookup() }
    }

    fun onGoogleAuthorized(authorized: Boolean) {
        settings.update { it.copy(googleAuthorized = authorized) }
        _state.update { it.copy(signInFailed = false) }
        if (authorized && settings.settings.value.spreadsheetId != null) {
            viewModelScope.launch { logRepository.refresh() }
        }
    }

    fun onGoogleSignInFailed() {
        _state.update { it.copy(signInFailed = true) }
    }

    /** Reads the sheet to check it, which never changes it, and saves the link only if it fits. */
    fun saveSheetLink(link: String) {
        val id = SpreadsheetLink.idFrom(link)
        if (id == null) {
            _state.update { it.copy(sheetStatus = SheetStatus.BAD_LINK) }
            return
        }
        _state.update { it.copy(sheetStatus = SheetStatus.CHECKING) }
        viewModelScope.launch {
            val status = try {
                val snapshot = sheets.read(id)
                when {
                    snapshot.logSheetId == null -> SheetStatus.NO_LOG_TAB
                    !snapshot.log.headerOk -> SheetStatus.UNEXPECTED_HEADERS
                    else -> {
                        settings.update { it.copy(spreadsheetId = id) }
                        logRepository.accept(snapshot)
                        SheetStatus.OK
                    }
                }
            } catch (e: SheetError) {
                when (e) {
                    SheetError.AuthRequired -> {
                        // Offer "Sign in" again instead of still claiming to be signed in.
                        settings.update { it.copy(googleAuthorized = false) }
                        SheetStatus.SIGN_IN_NEEDED
                    }
                    SheetError.NotFound -> SheetStatus.NOT_FOUND
                    SheetError.Forbidden -> SheetStatus.NO_ACCESS
                    SheetError.NoNetwork -> SheetStatus.NO_NETWORK
                    is SheetError.Http -> SheetStatus.ERROR
                }
            }
            _state.update { it.copy(sheetStatus = status) }
        }
    }

    fun chooseLanguage(language: AppLanguage) {
        settings.update { it.copy(language = language) }
        applyLanguage(language)
    }

    /** Works out which web lookup route the key allows. The result is saved by [WebLookup]. */
    private suspend fun detectLookup() {
        val key = keyVault.apiKey() ?: return
        val model = settings.settings.value.model ?: return
        _state.update { it.copy(checkingLookup = true) }
        webLookup.detect(key, model)
        _state.update { it.copy(checkingLookup = false) }
    }

    companion object {
        /** Tried in this order when no model is chosen yet. */
        val MODEL_PREFERENCE = listOf("gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite")
    }
}
