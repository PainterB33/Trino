package io.github.PainterB33.trino.data.sync

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.PainterB33.trino.data.account.AccountRepository
import io.github.PainterB33.trino.data.account.AccountState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Schedules sync work. Everything requires a connected network; the
 * periodic request keeps the album converging in the background and
 * the one-shot requests flush right after sign-in or a confirmed
 * discovery.
 */
@Singleton
class SyncScheduler
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) {
        private val workManager = WorkManager.getInstance(context)

        fun schedulePeriodic() {
            workManager.enqueueUniquePeriodicWork(
                PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(SYNC_INTERVAL_MINUTES, TimeUnit.MINUTES)
                    .setConstraints(CONSTRAINTS)
                    .build(),
            )
        }

        fun enqueueNow() {
            workManager.enqueueUniqueWork(
                NOW_WORK,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SyncWorker>()
                    .setConstraints(CONSTRAINTS)
                    .build(),
            )
        }

        private companion object {
            const val PERIODIC_WORK = "trino_sync_periodic"
            const val NOW_WORK = "trino_sync_now"
            const val SYNC_INTERVAL_MINUTES = 15L
            val CONSTRAINTS =
                Constraints
                    .Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
        }
    }

/**
 * Runs one [SyncEngine.syncNow] pass for the currently signed-in
 * account. No-ops (success) when signed out or when Firebase is not
 * configured; transient failures retry with backoff through WorkManager.
 */
@HiltWorker
class SyncWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted workerParams: WorkerParameters,
        private val syncEngine: SyncEngine,
        private val accountRepository: AccountRepository,
    ) : CoroutineWorker(appContext, workerParams) {
        @Suppress("TooGenericExceptionCaught") // worker boundary: any sync failure -> retry
        override suspend fun doWork(): Result {
            val uid =
                (accountRepository.state.first() as? AccountState.SignedIn)
                    ?.user
                    ?.uid
                    ?: return Result.success()
            return try {
                syncEngine.syncNow(uid)
                Result.success()
            } catch (e: IllegalStateException) {
                // Firebase not configured in this build: sync can never run.
                Log.w(TAG, "sync unavailable: Firebase not configured", e)
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "sync failed (attempt ${runAttemptCount + 1})", e)
                if (runAttemptCount >= MAX_ATTEMPTS) Result.success() else Result.retry()
            }
        }

        private companion object {
            const val TAG = "SyncWorker"
            const val MAX_ATTEMPTS = 5
        }
    }
