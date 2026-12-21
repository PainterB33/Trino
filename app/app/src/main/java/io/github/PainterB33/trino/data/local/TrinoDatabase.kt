package io.github.PainterB33.trino.data.local

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [ListeningEntity::class, DiscoveryEntity::class],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class TrinoDatabase : RoomDatabase() {
    abstract fun albumDao(): AlbumDao
}
