package io.github.PainterB33.trino.data.account

/** Signed-in account as the UI needs it; never carries credentials. */
data class AccountUser(
    val uid: String,
    val email: String?,
    val displayName: String?,
)

/**
 * Cloud account state. [AccountState.NotConfigured] means the build has
 * no Firebase configuration (missing google-services.json), in which
 * case every account feature reports itself unavailable.
 */
sealed interface AccountState {
    data object SignedOut : AccountState

    data class SignedIn(
        val user: AccountUser,
    ) : AccountState

    data object NotConfigured : AccountState
}

/** User-facing sign-in failure categories; the UI maps each to a string. */
enum class AuthError {
    INVALID_EMAIL,
    INVALID_CREDENTIALS,
    EMAIL_IN_USE,
    WEAK_PASSWORD,
    ACCOUNT_EXISTS_DIFFERENT_METHOD,
    NETWORK,
    TOO_MANY_REQUESTS,
    CANCELLED,
    NO_CREDENTIAL,
    UNAVAILABLE,
    UNKNOWN,
}

/** Outcome of an account operation; failures carry a mappable [AuthError]. */
sealed interface AuthResult {
    data object Success : AuthResult

    data class Failure(
        val error: AuthError,
    ) : AuthResult
}
