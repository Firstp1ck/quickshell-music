package io.github.firstp1ck.quickshellmusic.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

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
@TypeConverters(RowIds::class)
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

internal object RowIds {
    @TypeConverter
    fun toText(ids: List<Long>): String = ids.joinToString(",")

    @TypeConverter
    fun fromText(text: String): List<Long> = if (text.isEmpty()) emptyList() else text.split(',').map(String::toLong)
}
