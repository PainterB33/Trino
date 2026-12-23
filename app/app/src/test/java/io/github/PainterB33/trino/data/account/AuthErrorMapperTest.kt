package io.github.PainterB33.trino.data.account

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuthException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuthErrorMapperTest {
    @Test
    fun `maps firebase auth error codes`() {
        val cases =
            mapOf(
                "ERROR_INVALID_EMAIL" to AuthError.INVALID_EMAIL,
                "ERROR_WRONG_PASSWORD" to AuthError.INVALID_CREDENTIALS,
                "ERROR_INVALID_CREDENTIAL" to AuthError.INVALID_CREDENTIALS,
                "ERROR_USER_NOT_FOUND" to AuthError.INVALID_CREDENTIALS,
                "ERROR_USER_DISABLED" to AuthError.INVALID_CREDENTIALS,
                "ERROR_EMAIL_ALREADY_IN_USE" to AuthError.EMAIL_IN_USE,
                "ERROR_WEAK_PASSWORD" to AuthError.WEAK_PASSWORD,
                "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" to
                    AuthError.ACCOUNT_EXISTS_DIFFERENT_METHOD,
                "ERROR_NETWORK_REQUEST_FAILED" to AuthError.NETWORK,
                "ERROR_TOO_MANY_REQUESTS" to AuthError.TOO_MANY_REQUESTS,
                "ERROR_SOMETHING_ELSE" to AuthError.UNKNOWN,
            )
        for ((code, expected) in cases) {
            assertEquals(
                "code $code",
                expected,
                AuthErrorMapper.map(FirebaseAuthException(code, "message")),
            )
        }
    }

    @Test
    fun `maps credential manager cancellations and missing accounts`() {
        assertEquals(
            AuthError.CANCELLED,
            AuthErrorMapper.map(GetCredentialCancellationException("cancelled")),
        )
        assertEquals(AuthError.NO_CREDENTIAL, AuthErrorMapper.map(NoCredentialException("none")))
    }

    @Test
    fun `maps non auth failures to unknown`() {
        assertEquals(AuthError.UNKNOWN, AuthErrorMapper.map(FirebaseException("misc")))
        assertEquals(AuthError.UNKNOWN, AuthErrorMapper.map(IllegalStateException("boom")))
    }
}
