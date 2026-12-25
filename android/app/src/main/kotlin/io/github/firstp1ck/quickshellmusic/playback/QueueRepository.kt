package io.github.firstp1ck.quickshellmusic.playback

import androidx.room.withTransaction
import io.github.firstp1ck.quickshellmusic.data.MusicDatabase
import io.github.firstp1ck.quickshellmusic.data.PlaybackState
import io.github.firstp1ck.quickshellmusic.data.QueueEntryRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * A queued song. The same [path] can be queued twice, so [id] identifies the row.
 *
 * @property shufflePosition 0-based place in the shuffle order
 */
data class QueueRow(val id: Long, val path: String, val shufflePosition: Int)

/**
 * @property generation identifies the collection. Pass it to every save, so that a late one cannot
 *   write into a collection chosen meanwhile.
 * @property rows in queue order, with a complete shuffle order
 */
data class SavedQueue(val generation: Long, val rows: List<QueueRow>, val state: PlaybackState) {
    /** The first ID no row uses. The caller counts on from here. */
    val nextRowId: Long get() = (rows.maxOfOrNull { it.id } ?: 0) + 1
}

/** Stores the queue for the playback service, which owns it. */
class QueueRepository(private val database: MusicDatabase) {
    private val dao = database.queue()

    /** Changes with every folder choice, also when the current folder is chosen again. */
    val generation: Flow<Long> = database.folder().observe().map { it?.generation ?: 0 }.distinctUntilChanged()

    suspend fun load(): SavedQueue = database.withTransaction {
        val rows = dao.rows()
        // Ranks are the stored positions unless the order has gaps, which this repairs.
        val ranks = rows.sortedBy { it.shufflePosition }.withIndex().associate { (rank, row) -> row.id to rank }
        SavedQueue(
            generation = database.generation(),
            rows = rows.map { QueueRow(it.id, it.path, ranks.getValue(it.id)) },
            state = dao.state() ?: PlaybackState(),
        )
    }

    /**
     * Replaces the queue together with the state.
     *
     * @return false if nothing was saved, because the collection was replaced or [state] is older
     *   than the stored one
     * @throws IllegalArgumentException if row IDs repeat, the shuffle positions are not 0 to n-1,
     *   or the current row is not in [rows]
     */
    suspend fun save(generation: Long, rows: List<QueueRow>, state: PlaybackState): Boolean {
        val ids = rows.mapTo(HashSet()) { it.id }
        require(ids.size == rows.size) { "Queue row IDs repeat" }
        require(rows.map { it.shufflePosition }.sorted() == rows.indices.toList()) { "Broken shuffle order" }
        require(state.currentRowId == null || state.currentRowId in ids) { "The current row is not queued" }
        return database.withTransaction {
            val merged = database.mergeUnlessStale(state)
            if (!database.isCurrent(generation) || merged == null) return@withTransaction false
            dao.clear()
            dao.insert(rows.mapIndexed { index, row -> QueueEntryRow(row.id, row.path, index, row.shufflePosition) })
            dao.putState(merged)
            true
        }
    }

    /** Saves the state alone. @return false under the same conditions as [save], or if the current row is gone */
    suspend fun saveState(generation: Long, state: PlaybackState): Boolean = database.withTransaction {
        database.isCurrent(generation) && database.putStateUnlessStale(state)
    }
}

internal suspend fun MusicDatabase.generation(): Long = folder().get()?.generation ?: 0

internal suspend fun MusicDatabase.isCurrent(generation: Long): Boolean = generation() == generation

/** Must run in a transaction. */
internal suspend fun MusicDatabase.putStateUnlessStale(state: PlaybackState): Boolean {
    val merged = mergeUnlessStale(state) ?: return false
    if (merged.currentRowId != null && !queue().contains(merged.currentRowId)) return false
    queue().putState(merged)
    return true
}

/** Returns null for an older listen. Within one listen, "counted" is never taken back. */
private suspend fun MusicDatabase.mergeUnlessStale(state: PlaybackState): PlaybackState? {
    val stored = queue().state() ?: return state
    return when {
        state.listenId < stored.listenId -> null
        state.listenId == stored.listenId && stored.counted -> state.copy(counted = true)
        else -> state
    }
}
