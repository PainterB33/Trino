package io.github.PainterB33.trino.data.account

import android.app.Activity
import kotlinx.coroutines.flow.Flow

/**
 * Optional cloud account (Firebase Auth). Every call is a no-op-safe
 * [AuthResult.Failure] with [AuthError.UNAVAILABLE] when the build has
 * no Firebase configuration; the local album never depends on it.
 */
interface AccountRepository {
    /** Emits the current account state and every auth-state change. */
    val state: Flow<AccountState>

    suspend fun signUpWithEmail(
        email: String,
        password: String,
    ): AuthResult

    suspend fun signInWithEmail(
        email: String,
        password: String,
    ): AuthResult

    /** Google sign-in through Credential Manager; needs an Activity for the UI. */
    suspend fun signInWithGoogle(activity: Activity): AuthResult

    suspend fun signOut()
}
