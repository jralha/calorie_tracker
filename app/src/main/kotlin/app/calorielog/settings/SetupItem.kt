package app.calorielog.settings

/** A piece of one-time setup that is still missing. */
enum class SetupItem { GEMINI_KEY, GOOGLE_SIGN_IN, SHEET }

fun missingSetup(settings: Settings, keyVault: KeyVault): List<SetupItem> = buildList {
    if (keyVault.apiKey().isNullOrBlank() || settings.model.isNullOrBlank()) add(SetupItem.GEMINI_KEY)
    if (!settings.googleAuthorized) add(SetupItem.GOOGLE_SIGN_IN)
    if (settings.spreadsheetId.isNullOrBlank()) add(SetupItem.SHEET)
}
