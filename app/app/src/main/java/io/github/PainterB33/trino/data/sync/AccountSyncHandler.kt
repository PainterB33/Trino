package io.github.PainterB33.trino.data.sync

import io.github.PainterB33.trino.data.account.AccountRepository
import io.github.PainterB33.trino.data.account.AccountState
import io.github.PainterB33.trino.data.account.SessionOwner
import io.github.PainterB33.trino.data.local.TrinoDatabase
import io.github.PainterB33.trino.di.RealDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reacts to auth-state transitions (ADR-004):
 *
 * - Sign-in: adopt every `"local"` row into the new uid (idempotent —
 *   a no-op on process restarts), start the periodic worker and flush
 *   an immediate sync.
 * - Sign-out: delete every row of that uid locally so the device
 *   returns to an empty `"local"` profile; remote data is untouched.
 *
 * Instantiated eagerly by [io.github.PainterB33.trino.di.SyncModule]
 * so the collector starts with the app, not with the first screen.
 */
@Singleton
class AccountSyncHandler
    @Inject
    constructor(
        accountRepository: AccountRepository,
        @RealDatabase private val database: TrinoDatabase,
        private val scheduler: SyncScheduler,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var activeUid: String? = null

        init {
            scope.launch {
                accountRepository.state.collect { state ->
                    when (state) {
                        is AccountState.SignedIn -> onSignedIn(state.user.uid)
                        AccountState.SignedOut -> onSignedOut()
                        AccountState.NotConfigured -> Unit
                    }
                }
            }
        }

        private suspend fun onSignedIn(uid: String) {
            val previous = activeUid
            if (previous != null && previous != uid) {
                // Direct account switch without a SignedOut emission:
                // the previous account's local rows must not linger.
                database.albumDao().deleteOwnerData(previous)
            }
            if (previous != uid) {
                database.albumDao().adoptOwnerData(SessionOwner.LOCAL_OWNER, uid)
            }
            activeUid = uid
            scheduler.schedulePeriodic()
            scheduler.enqueueNow()
        }

        private suspend fun onSignedOut() {
            val uid = activeUid ?: return
            activeUid = null
            database.albumDao().deleteOwnerData(uid)
        }
    }
