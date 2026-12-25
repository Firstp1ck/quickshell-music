package io.github.firstp1ck.quickshellmusic.playback

import android.database.SQLException
import android.util.Log
import io.github.firstp1ck.quickshellmusic.data.PlaybackState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** @property state the state that marks the listen as counted */
internal data class CountedPlay(val path: String, val playedAt: Long, val state: PlaybackState)

/** @property queueChanged whether [rows] differ from the last save */
internal class Save(
    val generation: Long,
    val rows: List<QueueRow>,
    val state: PlaybackState,
    val queueChanged: Boolean,
    val play: CountedPlay? = null,
)

/**
 * Writes what the player reports, one after another and never on the caller's thread.
 *
 * It belongs to the app and not to the service, because the last writes have to finish after the
 * service ended, and before the next one loads the queue.
 */
internal class PlaybackWriter(
    scope: CoroutineScope,
    private val queue: QueueRepository,
    private val history: HistoryRepository,
) {
    private val waiting = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val unsavedPlays = ArrayDeque<Pair<Long, CountedPlay>>()
    private var queueUnsaved = false

    init {
        scope.launch { for (write in waiting) write() }
    }

    fun submit(save: Save) {
        waiting.trySend { write(save) }
    }

    /** Returns when everything submitted before is written or has failed. */
    suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        waiting.send { done.complete(Unit) }
        done.await()
    }

    private suspend fun write(save: Save) {
        save.play?.let { unsavedPlays += save.generation to it }
        queueUnsaved = queueUnsaved || save.queueChanged
        try {
            // Plays go first: once a state marks the listen as counted, its play is refused.
            while (unsavedPlays.isNotEmpty()) {
                val (generation, play) = unsavedPlays.first()
                history.recordPlay(generation, play.path, play.playedAt, play.state)
                unsavedPlays.removeFirst()
            }
            if (queueUnsaved) {
                queue.save(save.generation, save.rows, save.state)
                queueUnsaved = false
            } else {
                queue.saveState(save.generation, save.state)
            }
        } catch (e: SQLException) {
            // For example a full disk. The next save tries again. The message could name a song.
            Log.e("PlaybackWriter", "Playback state not saved: ${e.javaClass.simpleName}")
        }
    }
}
