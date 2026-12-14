package app.calorielog.chat

import app.calorielog.gemini.GeminiError

/** How a Gemini failure is described to the owner. */
internal fun GeminiError.toSendError(): SendError = when (this) {
    GeminiError.NoNetwork -> SendError.NO_NETWORK
    GeminiError.BadKey -> SendError.BAD_KEY
    GeminiError.NoAccess -> SendError.NO_ACCESS
    GeminiError.ModelUnavailable -> SendError.MODEL_UNAVAILABLE
    GeminiError.QuotaExceeded -> SendError.QUOTA
    GeminiError.OutOfCredits -> SendError.NO_CREDIT
    GeminiError.Blocked -> SendError.BLOCKED
    GeminiError.Server -> SendError.SERVER
    is GeminiError.Other -> SendError.OTHER
}
