package io.github.PainterB33.trino.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.PainterB33.trino.core.AlbumRepository
import io.github.PainterB33.trino.data.RoutedAlbumRepository
import io.github.PainterB33.trino.data.local.DemoSeedCallback
import io.github.PainterB33.trino.data.local.RoomAlbumRepository
import io.github.PainterB33.trino.data.local.TrinoDatabase
import io.github.PainterB33.trino.data.preferences.SettingsStore
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class RealDatabase

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DemoDatabase

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class RealRepository

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DemoRepository

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    @RealDatabase
    fun provideRealDatabase(
        @ApplicationContext context: Context,
    ): TrinoDatabase = Room.databaseBuilder(context, TrinoDatabase::class.java, REAL_DB_NAME).build()

    @Provides
    @Singleton
    @DemoDatabase
    fun provideDemoDatabase(
        @ApplicationContext context: Context,
        seedCallback: DemoSeedCallback,
    ): TrinoDatabase =
        Room
            .databaseBuilder(context, TrinoDatabase::class.java, DEMO_DB_NAME)
            .addCallback(seedCallback)
            .build()
            .also { seedCallback.database = it }

    @Provides
    @Singleton
    @RealRepository
    fun provideRealRepository(
        @RealDatabase database: TrinoDatabase,
    ): AlbumRepository = RoomAlbumRepository(database)

    @Provides
    @Singleton
    @DemoRepository
    fun provideDemoRepository(
        @DemoDatabase database: TrinoDatabase,
    ): AlbumRepository = RoomAlbumRepository(database)

    @Provides
    @Singleton
    fun provideAlbumRepository(
        @RealRepository real: AlbumRepository,
        @DemoRepository demo: AlbumRepository,
        settings: SettingsStore,
    ): AlbumRepository = RoutedAlbumRepository(real, demo, settings)

    @Provides
    @Singleton
    fun provideSpeciesCatalog(
        @ApplicationContext context: Context,
    ): SpeciesCatalog = SpeciesCatalog.load(context)

    private const val REAL_DB_NAME = "trino.db"
    private const val DEMO_DB_NAME = "trino_demo.db"
}
