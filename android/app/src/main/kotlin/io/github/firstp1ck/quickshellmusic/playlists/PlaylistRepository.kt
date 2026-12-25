package io.github.firstp1ck.quickshellmusic.playlists

import androidx.room.withTransaction
import io.github.firstp1ck.quickshellmusic.data.MusicDatabase
import io.github.firstp1ck.quickshellmusic.data.PlaylistEntryRow
import io.github.firstp1ck.quickshellmusic.data.PlaylistRow
import io.github.firstp1ck.quickshellmusic.playback.isCurrent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** [paths] can repeat a song and can name songs that are missing from the library. */
data class Playlist(val id: Long, val name: String, val paths: List<String>)

enum class PlaylistResult {
    DONE,
    INVALID_NAME,
    NAME_TAKEN,
    NO_SONGS,
    NOT_IN_LIBRARY,
    ALREADY_IN_PLAYLIST,

    /** The playlist was edited or deleted since the user saw it, or another folder was chosen. */
    CHANGED,
}

/** Every edit is one transaction. Any result other than [PlaylistResult.DONE] means nothing was changed. */
class PlaylistRepository(private val database: MusicDatabase) {
    private val dao = database.playlists()

    /** All playlists by name. */
    val playlists: Flow<List<Playlist>> = dao.observeAll()
        .map { all ->
            all.map { (row, entries) -> Playlist(row.id, row.name, entries.sortedBy { it.position }.map { it.path }) }
        }
        .distinctUntilChanged()

    /**
     * @param generation the folder generation [paths] were read from, or null if they come from the
     *   app's own data. After another folder was chosen, the result is [PlaylistResult.CHANGED].
     */
    suspend fun create(
        name: String,
        paths: List<String>,
        generation: Long? = null,
    ): PlaylistResult = database.withTransaction {
        when {
            generation != null && !database.isCurrent(generation) -> PlaylistResult.CHANGED
            !isValidPlaylistName(name) -> PlaylistResult.INVALID_NAME
            paths.isEmpty() -> PlaylistResult.NO_SONGS
            dao.nameExists(name) -> PlaylistResult.NAME_TAKEN
            else -> {
                write(dao.insert(PlaylistRow(name = name)), paths)
                PlaylistResult.DONE
            }
        }
    }

    suspend fun delete(id: Long): PlaylistResult =
        if (dao.delete(id) == 1) PlaylistResult.DONE else PlaylistResult.CHANGED

    /** Appends a library song that is not in the playlist yet. */
    suspend fun add(id: Long, path: String): PlaylistResult = database.withTransaction {
        val paths = dao.paths(id)
        when {
            !dao.exists(id) -> PlaylistResult.CHANGED
            !database.library().contains(path) -> PlaylistResult.NOT_IN_LIBRARY
            path in paths -> PlaylistResult.ALREADY_IN_PLAYLIST
            else -> {
                dao.insertEntries(listOf(PlaylistEntryRow(id, paths.size, path)))
                PlaylistResult.DONE
            }
        }
    }

    /**
     * Removes one entry.
     *
     * @param seen the whole playlist as the user saw it. [position] and [path] alone could match a
     *   duplicate that was inserted meanwhile.
     */
    suspend fun remove(id: Long, position: Int, path: String, seen: List<String>): PlaylistResult =
        database.withTransaction {
            val paths = dao.paths(id)
            if (paths != seen || paths.getOrNull(position) != path) {
                PlaylistResult.CHANGED
            } else {
                dao.clearEntries(id)
                write(id, paths.filterIndexed { index, _ -> index != position })
                PlaylistResult.DONE
            }
        }

    private suspend fun write(id: Long, paths: List<String>) =
        dao.insertEntries(paths.mapIndexed { position, path -> PlaylistEntryRow(id, position, path) })
}

/** The desktop player's rule, so that every name also works as a file name there. */
fun isValidPlaylistName(name: String): Boolean =
    name.isNotBlank() && !name.startsWith(".") && name.none { it in "/\r\n\u0000" } &&
        name.toByteArray().size <= MAX_NAME_BYTES

private const val MAX_NAME_BYTES = 200
