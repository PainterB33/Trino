package io.github.PainterB33.trino.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.PainterB33.trino.data.sync.CloudStore
import io.github.PainterB33.trino.data.sync.FirestoreCloudStore
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SyncModule {
    @Provides
    @Singleton
    fun provideCloudStore(store: FirestoreCloudStore): CloudStore = store
}
