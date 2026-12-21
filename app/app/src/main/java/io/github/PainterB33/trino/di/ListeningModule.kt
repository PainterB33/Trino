package io.github.PainterB33.trino.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.PainterB33.trino.audio.AudioCapture
import io.github.PainterB33.trino.audio.AudioSource
import io.github.PainterB33.trino.core.AlbumRepository
import io.github.PainterB33.trino.core.Classifier
import io.github.PainterB33.trino.core.Clock
import io.github.PainterB33.trino.core.ConfirmDiscovery
import io.github.PainterB33.trino.core.IdGenerator
import io.github.PainterB33.trino.core.SystemClock
import io.github.PainterB33.trino.core.UuidIdGenerator
import io.github.PainterB33.trino.inference.ModelMeta
import io.github.PainterB33.trino.inference.OrtClassifier
import javax.inject.Singleton

/** Bindings for the listening pipeline: model metadata, classifier, audio and album rules. */
@Module
@InstallIn(SingletonComponent::class)
object ListeningModule {
    @Provides
    @Singleton
    fun provideModelMeta(
        @ApplicationContext context: Context,
    ): ModelMeta = ModelMeta.load(context)

    @Provides
    @Singleton
    fun provideClock(): Clock = SystemClock()

    @Provides
    @Singleton
    fun provideIdGenerator(): IdGenerator = UuidIdGenerator()

    @Provides
    @Singleton
    fun provideConfirmDiscovery(
        repository: AlbumRepository,
        clock: Clock,
        idGenerator: IdGenerator,
    ): ConfirmDiscovery = ConfirmDiscovery(repository, clock, idGenerator)

    @Provides
    @Singleton
    fun provideClassifier(impl: OrtClassifier): Classifier = impl

    @Provides
    @Singleton
    fun provideAudioSource(impl: AudioCapture): AudioSource = impl
}
