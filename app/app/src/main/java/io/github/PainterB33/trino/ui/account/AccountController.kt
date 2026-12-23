package io.github.PainterB33.trino.ui.account

import android.app.Activity
import io.github.PainterB33.trino.data.account.AccountRepository
import io.github.PainterB33.trino.data.account.AccountState
import io.github.PainterB33.trino.data.account.AuthError
import io.github.PainterB33.trino.data.account.AuthResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * UI-facing state for the optional cloud account: auth state from the
 * repository plus busy/error flags for the sign-in forms. Without an
 * account the rest of the app works exactly the same.
 */
@Singleton
class AccountController
    @Inject
    constructor(
        private val repository: AccountRepository,
    ) {
        data class UiState(
            val account: AccountState = AccountState.SignedOut,
            val busy: Boolean = false,
            val error: AuthError? = null,
        )

        private val _ui = MutableStateFlow(UiState())
        val ui: StateFlow<UiState> = _ui.asStateFlow()

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        init {
            scope.launch {
                repository.state.collect { state ->
                    _ui.update { it.copy(account = state, error = null) }
                }
            }
        }

        fun signInWithEmail(
            email: String,
            password: String,
        ) = runAuth { repository.signInWithEmail(email, password) }

        fun signUpWithEmail(
            email: String,
            password: String,
        ) = runAuth { repository.signUpWithEmail(email, password) }

        fun signInWithGoogle(activity: Activity) = runAuth { repository.signInWithGoogle(activity) }

        fun signOut() {
            scope.launch { repository.signOut() }
        }

        private fun runAuth(block: suspend () -> AuthResult) {
            if (_ui.value.busy) return
            scope.launch {
                _ui.update { it.copy(busy = true, error = null) }
                when (val result = block()) {
                    AuthResult.Success -> Unit
                    is AuthResult.Failure -> _ui.update { it.copy(error = result.error) }
                }
                _ui.update { it.copy(busy = false) }
            }
        }
    }
