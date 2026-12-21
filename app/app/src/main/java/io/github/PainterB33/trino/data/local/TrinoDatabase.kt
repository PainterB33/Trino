package io.github.PainterB33.trino.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [ListeningEntity::class, DiscoveryEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class TrinoDatabase : RoomDatabase() {
    abstract fun albumDao(): AlbumDao
}
