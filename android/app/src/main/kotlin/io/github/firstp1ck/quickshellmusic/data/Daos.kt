package io.github.firstp1ck.quickshellmusic.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import io.github.firstp1ck.quickshellmusic.library.Song
import kotlinx.coroutines.flow.Flow

// Android 10 ships SQLite 3.22, so queries here cannot use ON CONFLICT DO UPDATE (3.24)
// or window functions (3.25).

/** Android 10's SQLite accepts at most 999 variables in one query. */
const val MAX_QUERY_VALUES = 900

private const val SONGS = """
        SELECT l.path, l.title, l.artist, l.album, l.durationMs, l.modifiedAt,
               COALESCE(s.plays, 0) AS plays, COALESCE(s.lastPlayedAt, 0) AS lastPlayedAt,
               COALESCE(s.favorite, 0) AS favorite
        FROM library l LEFT JOIN track_stats s ON s.path = l.path"""

@Dao
interface FolderDao {
    @Query("SELECT * FROM music_folder")
    suspend fun get(): MusicFolderRow?

    @Query("SELECT * FROM music_folder")
    fun observe(): Flow<MusicFolderRow?>

    @Upsert
    suspend fun put(folder: MusicFolderRow)
}

@Dao
interface LibraryDao {
    @Query(SONGS)
    fun observeSongs(): Flow<List<Song>>

    @Query("$SONGS WHERE l.path = :path")
    fun observeSong(path: String): Flow<Song?>

    @Query("SELECT * FROM library")
    suspend fun all(): List<LibraryRow>

    /** @param paths at most [MAX_QUERY_VALUES] */
    @Query("SELECT * FROM library WHERE path IN (:paths)")
    suspend fun find(paths: List<String>): List<LibraryRow>

    @Query("SELECT EXISTS(SELECT 1 FROM library WHERE path = :path)")
    suspend fun contains(path: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM library)")
    suspend fun hasSongs(): Boolean

    @Upsert
    suspend fun put(song: LibraryRow)

    @Query("UPDATE library SET documentId = :documentId WHERE path = :path")
    suspend fun setDocumentId(path: String, documentId: String)

    @Delete
    suspend fun delete(songs: List<LibraryRow>)

    @Query("DELETE FROM library")
    suspend fun clear()
}

@Dao
interface HistoryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addStats(stats: TrackStatsRow)

    @Query("UPDATE track_stats SET favorite = 1 - favorite WHERE path = :path")
    suspend fun toggleFavorite(path: String)

    @Query("UPDATE track_stats SET plays = plays + 1, lastPlayedAt = :playedAt WHERE path = :path")
    suspend fun count(path: String, playedAt: Long)

    @Query("SELECT * FROM plays ORDER BY id DESC")
    fun observePlays(): Flow<List<Play>>

    @Query("SELECT * FROM plays ORDER BY id DESC LIMIT 1")
    suspend fun latestPlay(): Play?

    @Upsert
    suspend fun putPlay(play: Play)

    @Query("DELETE FROM plays WHERE id NOT IN (SELECT id FROM plays ORDER BY id DESC LIMIT :limit)")
    suspend fun trimPlays(limit: Int)

    @Query("DELETE FROM track_stats")
    suspend fun clearStats()

    @Query("DELETE FROM plays")
    suspend fun clearPlays()
}

@Dao
interface PlaylistDao {
    @Transaction
    @Query("SELECT * FROM playlists ORDER BY name")
    fun observeAll(): Flow<List<PlaylistWithEntries>>

    @Query("SELECT EXISTS(SELECT 1 FROM playlists WHERE id = :id)")
    suspend fun exists(id: Long): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM playlists WHERE name = :name)")
    suspend fun nameExists(name: String): Boolean

    @Query("SELECT path FROM playlist_entries WHERE playlistId = :id ORDER BY position")
    suspend fun paths(id: Long): List<String>

    @Insert
    suspend fun insert(playlist: PlaylistRow): Long

    @Insert
    suspend fun insertEntries(entries: List<PlaylistEntryRow>)

    @Query("DELETE FROM playlist_entries WHERE playlistId = :id")
    suspend fun clearEntries(id: Long)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("DELETE FROM playlists")
    suspend fun clear()
}

@Dao
interface QueueDao {
    @Query("SELECT * FROM queue_entries ORDER BY position")
    suspend fun rows(): List<QueueEntryRow>

    @Query("SELECT EXISTS(SELECT 1 FROM queue_entries WHERE id = :id)")
    suspend fun contains(id: Long): Boolean

    @Insert
    suspend fun insert(rows: List<QueueEntryRow>)

    @Query("DELETE FROM queue_entries")
    suspend fun clear()

    @Query("SELECT * FROM playback_state")
    suspend fun state(): PlaybackState?

    @Upsert
    suspend fun putState(state: PlaybackState)

    @Query("DELETE FROM playback_state")
    suspend fun clearState()
}
