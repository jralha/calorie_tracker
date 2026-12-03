package app.calorielog.ui.common

import androidx.annotation.StringRes
import app.calorielog.R
import app.calorielog.settings.SetupItem
import app.calorielog.sheets.LogFailure

@StringRes
fun LogFailure.messageRes(): Int = when (this) {
    LogFailure.NO_NETWORK -> R.string.failure_no_network
    LogFailure.SIGN_IN_NEEDED -> R.string.failure_sign_in_needed
    LogFailure.SHEET_NOT_FOUND -> R.string.failure_sheet_not_found
    LogFailure.NO_ACCESS -> R.string.failure_no_access
    LogFailure.NO_LOG_TAB -> R.string.failure_no_log_tab
    LogFailure.UNEXPECTED_HEADERS -> R.string.failure_unexpected_headers
    LogFailure.WRITE_FAILED -> R.string.failure_write_failed
    LogFailure.NOT_VERIFIED -> R.string.failure_not_verified
    LogFailure.SHEET_ERROR -> R.string.failure_sheet_error
}

@StringRes
fun SetupItem.messageRes(): Int = when (this) {
    SetupItem.GEMINI_KEY -> R.string.setup_missing_key
    SetupItem.GOOGLE_SIGN_IN -> R.string.setup_missing_google
    SetupItem.SHEET -> R.string.setup_missing_sheet
}
