package io.github.PainterB33.trino.data.local

import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.ListeningOrigin
import io.github.PainterB33.trino.core.ListeningOutcome
import io.github.PainterB33.trino.core.ListeningRecord
import io.github.PainterB33.trino.core.SyncState
import java.time.Instant

fun ListeningRecord.toEntity(): ListeningEntity =
    ListeningEntity(
        id = id,
        ownerId = ownerId,
        outcome = outcome.name,
        speciesCode = speciesCode,
        confidence = confidence,
        origin = origin.name,
        timestamp = timestamp.toEpochMilli(),
        modelVersion = modelVersion,
        durationMs = durationMs,
        lat = lat,
        lon = lon,
        deleted = deleted,
        updatedAt = updatedAt.toEpochMilli(),
        syncState = syncState.name,
        inferenceMs = inferenceMs,
    )

fun ListeningEntity.toDomain(): ListeningRecord =
    ListeningRecord(
        id = id,
        ownerId = ownerId,
        outcome = ListeningOutcome.valueOf(outcome),
        speciesCode = speciesCode,
        confidence = confidence,
        origin = ListeningOrigin.valueOf(origin),
        timestamp = Instant.ofEpochMilli(timestamp),
        modelVersion = modelVersion,
        durationMs = durationMs,
        lat = lat,
        lon = lon,
        deleted = deleted,
        updatedAt = Instant.ofEpochMilli(updatedAt),
        syncState = SyncState.valueOf(syncState),
        inferenceMs = inferenceMs,
    )

fun Discovery.toEntity(): DiscoveryEntity =
    DiscoveryEntity(
        ownerId = ownerId,
        speciesCode = speciesCode,
        discoveredAt = discoveredAt.toEpochMilli(),
        listeningId = listeningId,
        updatedAt = updatedAt.toEpochMilli(),
        syncState = syncState.name,
    )

fun DiscoveryEntity.toDomain(): Discovery =
    Discovery(
        ownerId = ownerId,
        speciesCode = speciesCode,
        discoveredAt = Instant.ofEpochMilli(discoveredAt),
        listeningId = listeningId,
        updatedAt = Instant.ofEpochMilli(updatedAt),
        syncState = SyncState.valueOf(syncState),
    )
