package io.github.firstp1ck.quickshellmusic.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    version = 1,
    entities = [
        MusicFolderRow::class,
        LibraryRow::class,
        TrackStatsRow::class,
        Play::class,
        PlaylistRow::class,
        PlaylistEntryRow::class,
        QueueEntryRow::class,
        PlaybackState::class,
    ],
)
abstract class MusicDatabase : RoomDatabase() {
    abstract fun folder(): FolderDao
    abstract fun library(): LibraryDao
    abstract fun history(): HistoryDao
    abstract fun playlists(): PlaylistDao
    abstract fun queue(): QueueDao

    companion object {
        /** Opens the app's database. Every later version needs a migration; there is no destructive fallback. */
        fun open(context: Context): MusicDatabase =
            Room.databaseBuilder(context, MusicDatabase::class.java, "music.db").build()
    }
}
