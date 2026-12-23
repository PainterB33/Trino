package io.github.PainterB33.trino.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.PainterB33.trino.data.account.AccountRepository
import io.github.PainterB33.trino.data.account.FirebaseAccountRepository
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AccountModule {
    @Provides
    @Singleton
    fun provideAccountRepository(
        @ApplicationContext context: Context,
    ): AccountRepository = FirebaseAccountRepository(context)
}
