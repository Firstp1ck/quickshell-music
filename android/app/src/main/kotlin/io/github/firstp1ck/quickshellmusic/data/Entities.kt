package io.github.firstp1ck.quickshellmusic.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

/** The only allowed key of the single-row tables. */
const val SINGLE_ROW = 1

/**
 * The chosen folder. It lives in the database, not in preferences, so that choosing another
 * folder and clearing the old collection is one transaction.
 *
 * [generation] grows with every choice. Scans and imports that started before a change compare it and
 * give up, because the document IDs they read belong to the old folder.
 *
 * [collection] grows only when the user says that the songs are others. Playback compares this one:
 * it stores paths, which stay valid when the same songs are in a new place.
 */
@Entity(tableName = "music_folder")
data class MusicFolderRow(
    @PrimaryKey val id: Int = SINGLE_ROW,
    val treeUri: String,
    val generation: Long,
    val collection: Long,
)

/**
 * A scanned file. [size] and [modifiedAt] are null when unknown, which makes the next scan read it again.
 *
 * Other tables refer to [path] without a foreign key, because history, playlists and the queue
 * outlive a file that is missing for a while.
 */
@Entity(tableName = "library")
data class LibraryRow(
    @PrimaryKey val path: String,
    val documentId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long?,
    val size: Long?,
    val modifiedAt: Long?,
)

/** Times are milliseconds since 1970. [lastPlayedAt] is 0 for a song that was never counted. */
@Entity(tableName = "track_stats")
data class TrackStatsRow(
    @PrimaryKey val path: String,
    val plays: Int = 0,
    val lastPlayedAt: Long = 0,
    val favorite: Boolean = false,
)

@Entity(tableName = "plays")
data class Play(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val path: String,
    val playedAt: Long,
)

@Entity(tableName = "playlists", indices = [Index("name", unique = true)])
data class PlaylistRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
)

@Entity(
    tableName = "playlist_entries",
    primaryKeys = ["playlistId", "position"],
    foreignKeys = [
        ForeignKey(PlaylistRow::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class PlaylistEntryRow(
    val playlistId: Long,
    val position: Int,
    val path: String,
)

/** [entries] come in no particular order. */
data class PlaylistWithEntries(
    @Embedded val playlist: PlaylistRow,
    @Relation(parentColumn = "id", entityColumn = "playlistId") val entries: List<PlaylistEntryRow>,
)

@Entity(
    tableName = "queue_entries",
    indices = [Index("position", unique = true), Index("shufflePosition", unique = true)],
)
data class QueueEntryRow(
    @PrimaryKey val id: Long,
    val path: String,
    val position: Int,
    val shufflePosition: Int,
)

enum class RepeatMode { OFF, ALL, ONE }

/**
 * What a restart restores.
 *
 * @property listenId number of the current listen. Increase it for every new listen, also when
 *   repeat-one starts over. It lets the database reject a save that is older than the stored one.
 * @property listenedMs time heard in this listen
 * @property counted whether this listen already counts as a play
 * @property shuffleHistory IDs of rows that played before the current shuffle pass, oldest first. The
 *   last one is the row of this pass that follows them. Rows can repeat or be gone from the queue.
 */
@Entity(
    tableName = "playback_state",
    foreignKeys = [
        ForeignKey(QueueEntryRow::class, ["id"], ["currentRowId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("currentRowId")],
)
data class PlaybackState(
    @PrimaryKey val id: Int = SINGLE_ROW,
    val currentRowId: Long? = null,
    val positionMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val listenId: Long = 0,
    val listenedMs: Long = 0,
    val counted: Boolean = false,
    val shuffleHistory: List<Long> = emptyList(),
) {
    init {
        require(id == SINGLE_ROW) { "playback_state has a single row" }
        require(positionMs >= 0 && listenedMs >= 0 && listenId >= 0) { "Negative playback state" }
    }
}
