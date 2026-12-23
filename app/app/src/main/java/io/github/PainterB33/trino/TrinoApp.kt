package io.github.PainterB33.trino

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import io.github.PainterB33.trino.data.sync.AccountSyncHandler
import javax.inject.Inject

@HiltAndroidApp
class TrinoApp :
    Application(),
    Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    /**
     * Injected only so Hilt instantiates it at startup: its init block
     * begins collecting auth state for sign-in adoption and sign-out
     * cleanup.
     */
    @Inject
    lateinit var accountSyncHandler: AccountSyncHandler

    override val workManagerConfiguration: Configuration
        get() =
            Configuration
                .Builder()
                .setWorkerFactory(workerFactory)
                .build()
}
