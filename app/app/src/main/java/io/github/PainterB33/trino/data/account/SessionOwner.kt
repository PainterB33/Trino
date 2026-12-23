package io.github.PainterB33.trino.data.account

import io.github.PainterB33.trino.data.preferences.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves the effective album owner for new rows: the signed-in
 * user's uid, or [LOCAL_OWNER] when signed out **or** when demo mode
 * is on — demo data must stay local and can never reach the cloud.
 */
@Singleton
class SessionOwner
    @Inject
    constructor(
        accountRepository: AccountRepository,
        settings: SettingsStore,
    ) {
        val ownerId: Flow<String> =
            combine(settings.demoMode, accountRepository.state) { demo, state ->
                when {
                    demo -> LOCAL_OWNER
                    state is AccountState.SignedIn -> state.user.uid
                    else -> LOCAL_OWNER
                }
            }.distinctUntilChanged()

        suspend fun current(): String = ownerId.first()

        companion object {
            const val LOCAL_OWNER = "local"
        }
    }
