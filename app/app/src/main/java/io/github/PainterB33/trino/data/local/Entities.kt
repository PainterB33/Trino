package io.github.PainterB33.trino.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room row for one logged inference. Timestamps are epoch milliseconds;
 * enums are stored as their [name]. Never contains audio.
 */
@Entity(
    tableName = "listenings",
    indices = [Index("ownerId"), Index("ownerId", "timestamp")],
)
data class ListeningEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val outcome: String,
    val speciesCode: String?,
    val confidence: Double?,
    val origin: String,
    val timestamp: Long,
    val modelVersion: String,
    val durationMs: Long,
    val lat: Double?,
    val lon: Double?,
    val deleted: Boolean,
    val updatedAt: Long,
    val syncState: String,
    val inferenceMs: Double?,
)

/**
 * Room row for a discovered species. The primary key (ownerId, speciesCode)
 * makes a duplicate discovery impossible by construction.
 */
@Entity(tableName = "discoveries", primaryKeys = ["ownerId", "speciesCode"])
data class DiscoveryEntity(
    val ownerId: String,
    val speciesCode: String,
    val discoveredAt: Long,
    val listeningId: String,
    val updatedAt: Long,
    val syncState: String,
)
