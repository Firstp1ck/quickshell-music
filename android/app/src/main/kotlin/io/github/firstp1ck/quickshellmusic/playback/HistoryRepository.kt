package io.github.firstp1ck.quickshellmusic.playback

import androidx.room.withTransaction
import io.github.firstp1ck.quickshellmusic.data.MusicDatabase
import io.github.firstp1ck.quickshellmusic.data.PlaybackState
import io.github.firstp1ck.quickshellmusic.data.Play
import io.github.firstp1ck.quickshellmusic.data.TrackStatsRow
import kotlinx.coroutines.flow.Flow

internal const val RECENT_LIMIT = 100

class HistoryRepository(private val database: MusicDatabase) {
    /** Last played, latest first. */
    val recent: Flow<List<Play>> = database.history().observePlays()

    /**
     * Counts a listen and marks it as counted, both or neither.
     *
     * @param collection from [QueueRepository.load]
     * @param state the current state with [PlaybackState.counted] set
     * @return false if this listen was already counted or the collection was replaced
     */
    suspend fun recordPlay(collection: Long, path: String, playedAt: Long, state: PlaybackState): Boolean {
        require(state.counted) { "A recorded play must be marked as counted" }
        return database.withTransaction {
            val stored = database.queue().state()
            val alreadyCounted = stored != null && stored.listenId == state.listenId && stored.counted
            if (alreadyCounted || database.collection() != collection) return@withTransaction false
            val history = database.history()
            history.addStats(TrackStatsRow(path))
            history.count(path, playedAt)
            val latest = history.latestPlay()
            // A direct repeat moves the latest entry instead of adding another one.
            val entry = latest?.takeIf { it.path == path } ?: Play(path = path, playedAt = playedAt)
            history.putPlay(entry.copy(playedAt = playedAt))
            history.trimPlays(RECENT_LIMIT)
            database.putStateUnlessStale(state)
            true
        }
    }
}
