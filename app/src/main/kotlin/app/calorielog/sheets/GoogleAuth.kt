package app.calorielog.sheets

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await

sealed interface AuthStep {
    data object Authorized : AuthStep
    class NeedsConsent(val intent: PendingIntent) : AuthStep
    data object Failed : AuthStep
}

/**
 * Google authorization for the Sheets API. The scope has to be the full spreadsheets one: the
 * narrower `drive.file` cannot open a sheet the app did not create.
 */
class GoogleAuth(private val context: Context) : TokenProvider {
    private val scopes = listOf(Scope(SHEETS_SCOPE))
    private val request = AuthorizationRequest.builder().setRequestedScopes(scopes).build()

    @Volatile
    private var account: Account? = null

    /** Starts sign-in. [AuthStep.NeedsConsent] carries the Google screen to show. */
    suspend fun begin(): AuthStep = try {
        val result = authorize()
        val pending = result.pendingIntent
        when {
            result.hasResolution() && pending != null -> AuthStep.NeedsConsent(pending)
            result.accessToken != null -> AuthStep.Authorized
            else -> AuthStep.Failed
        }
    } catch (e: Exception) {
        AuthStep.Failed
    }

    /** Call with the result of the consent screen. True when access was granted. */
    fun finish(data: Intent?): Boolean = try {
        val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
        remember(result)
        result.accessToken != null
    } catch (e: ApiException) {
        false
    }

    override suspend fun token(): String {
        val result = try {
            authorize()
        } catch (e: ApiException) {
            throw if (e.statusCode == CommonStatusCodes.NETWORK_ERROR) SheetError.NoNetwork else SheetError.AuthRequired
        } catch (e: Exception) {
            throw SheetError.AuthRequired
        }
        if (result.hasResolution()) throw SheetError.AuthRequired
        return result.accessToken ?: throw SheetError.AuthRequired
    }

    override suspend fun invalidate(token: String) {
        runCatching {
            Identity.getAuthorizationClient(context)
                .clearToken(ClearTokenRequest.builder().setToken(token).build())
                .await()
        }
    }

    /** Withdraws the app's access where the account is known; otherwise only forgets the token. */
    suspend fun signOut() {
        runCatching {
            val current = account ?: authorize().let { account }
            if (current != null) {
                Identity.getAuthorizationClient(context)
                    .revokeAccess(RevokeAccessRequest.builder().setAccount(current).setScopes(scopes).build())
                    .await()
            }
        }
        account = null
    }

    private suspend fun authorize(): AuthorizationResult =
        Identity.getAuthorizationClient(context).authorize(request).await().also(::remember)

    private fun remember(result: AuthorizationResult) {
        runCatching { result.toGoogleSignInAccount()?.account }.getOrNull()?.let { account = it }
    }

    companion object {
        const val SHEETS_SCOPE = "https://www.googleapis.com/auth/spreadsheets"
    }
}
