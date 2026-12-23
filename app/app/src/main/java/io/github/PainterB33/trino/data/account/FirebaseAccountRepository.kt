package io.github.PainterB33.trino.data.account

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Firebase Auth backed [AccountRepository]. When the build has no
 * google-services.json, [FirebaseApp] never initializes and every
 * operation reports [AuthError.UNAVAILABLE] instead of crashing.
 */
class FirebaseAccountRepository
    constructor(
        @ApplicationContext private val context: Context,
    ) : AccountRepository {
        private val appContext = context.applicationContext
        private val auth: FirebaseAuth? =
            FirebaseApp.getApps(appContext).firstOrNull()?.let { FirebaseAuth.getInstance(it) }

        override val state: Flow<AccountState> =
            callbackFlow {
                val firebaseAuth = auth
                if (firebaseAuth == null) {
                    trySend(AccountState.NotConfigured)
                    close()
                    return@callbackFlow
                }
                val listener =
                    FirebaseAuth.AuthStateListener { changed ->
                        trySend(changed.currentUser.toAccountState())
                    }
                firebaseAuth.addAuthStateListener(listener)
                awaitClose { firebaseAuth.removeAuthStateListener(listener) }
            }

        override suspend fun signUpWithEmail(
            email: String,
            password: String,
        ): AuthResult =
            runAuth { firebaseAuth ->
                firebaseAuth.createUserWithEmailAndPassword(email.trim(), password).await()
                AuthResult.Success
            }

        override suspend fun signInWithEmail(
            email: String,
            password: String,
        ): AuthResult =
            runAuth { firebaseAuth ->
                firebaseAuth.signInWithEmailAndPassword(email.trim(), password).await()
                AuthResult.Success
            }

        override suspend fun signInWithGoogle(activity: Activity): AuthResult =
            runAuth { firebaseAuth ->
                val webClientId =
                    resolveWebClientId()
                        ?: return@runAuth AuthResult.Failure(AuthError.UNAVAILABLE)
                val googleIdOption =
                    GetGoogleIdOption
                        .Builder()
                        .setFilterByAuthorizedAccounts(false)
                        .setServerClientId(webClientId)
                        .build()
                val request =
                    GetCredentialRequest
                        .Builder()
                        .addCredentialOption(googleIdOption)
                        .build()
                val result =
                    try {
                        CredentialManager.create(appContext).getCredential(activity, request)
                    } catch (e: GetCredentialCancellationException) {
                        return@runAuth AuthResult.Failure(AuthErrorMapper.map(e))
                    } catch (e: NoCredentialException) {
                        return@runAuth AuthResult.Failure(AuthErrorMapper.map(e))
                    }
                val credential = result.credential as? CustomCredential
                if (credential?.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    return@runAuth AuthResult.Failure(AuthError.UNKNOWN)
                }
                val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val firebaseCredential = GoogleAuthProvider.getCredential(googleCredential.idToken, null)
                firebaseAuth.signInWithCredential(firebaseCredential).await()
                AuthResult.Success
            }

        override suspend fun signOut() {
            auth?.signOut()
        }

        @Suppress("TooGenericExceptionCaught") // auth boundary: anything unexpected -> UNKNOWN
        private suspend fun runAuth(block: suspend (FirebaseAuth) -> AuthResult): AuthResult =
            try {
                val firebaseAuth = auth ?: return AuthResult.Failure(AuthError.UNAVAILABLE)
                block(firebaseAuth)
            } catch (e: FirebaseException) {
                AuthResult.Failure(AuthErrorMapper.map(e))
            } catch (e: GetCredentialException) {
                AuthResult.Failure(AuthErrorMapper.map(e))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AuthResult.Failure(AuthErrorMapper.map(e))
            }

        /**
         * The google-services plugin emits `default_web_client_id` from the
         * project's web OAuth client; looked up by name so builds without
         * google-services.json still compile and simply report unavailable.
         */
        private fun resolveWebClientId(): String? {
            val resId =
                appContext.resources.getIdentifier(
                    WEB_CLIENT_ID_RESOURCE,
                    "string",
                    appContext.packageName,
                )
            return resId.takeIf { it != 0 }?.let { appContext.getString(it) }
        }

        private fun FirebaseUser?.toAccountState(): AccountState =
            this
                ?.let {
                    AccountState.SignedIn(
                        AccountUser(uid = it.uid, email = it.email, displayName = it.displayName),
                    )
                } ?: AccountState.SignedOut

        private companion object {
            const val WEB_CLIENT_ID_RESOURCE = "default_web_client_id"
        }
    }
