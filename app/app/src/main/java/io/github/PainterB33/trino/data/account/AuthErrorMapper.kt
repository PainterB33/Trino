package io.github.PainterB33.trino.data.account

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuthException

/** Maps provider exceptions to [AuthError]; kept pure for unit tests. */
internal object AuthErrorMapper {
    fun map(throwable: Throwable): AuthError =
        when (throwable) {
            is GetCredentialCancellationException -> AuthError.CANCELLED
            is NoCredentialException -> AuthError.NO_CREDENTIAL
            is GetCredentialException -> AuthError.UNKNOWN
            is FirebaseAuthException -> mapErrorCode(throwable.errorCode)
            is FirebaseException -> AuthError.UNKNOWN
            else -> AuthError.UNKNOWN
        }

    private fun mapErrorCode(errorCode: String): AuthError =
        when (errorCode) {
            "ERROR_INVALID_EMAIL" -> AuthError.INVALID_EMAIL
            "ERROR_WRONG_PASSWORD",
            "ERROR_INVALID_CREDENTIAL",
            "ERROR_USER_NOT_FOUND",
            "ERROR_USER_DISABLED",
            -> AuthError.INVALID_CREDENTIALS
            "ERROR_EMAIL_ALREADY_IN_USE" -> AuthError.EMAIL_IN_USE
            "ERROR_WEAK_PASSWORD" -> AuthError.WEAK_PASSWORD
            "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" ->
                AuthError.ACCOUNT_EXISTS_DIFFERENT_METHOD
            "ERROR_NETWORK_REQUEST_FAILED" -> AuthError.NETWORK
            "ERROR_TOO_MANY_REQUESTS" -> AuthError.TOO_MANY_REQUESTS
            else -> AuthError.UNKNOWN
        }
}
