package io.github.firstp1ck.quickshellmusic.playback

import io.github.firstp1ck.quickshellmusic.data.RepeatMode

/**
 * What the player shows. Look up song details by path in the library.
 *
 * @property queue every row in queue order, as saved to a playlist
 * @property playing whether to show a pause button. True while buffering, false during a phone call.
 * @property buffering whether [playing] is still waiting for the file
 * @property durationMs null until the player knows it. The library usually knows it earlier.
 */
data class PlayerState(
    val queue: List<QueueRow> = emptyList(),
    val currentRowId: Long? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val durationMs: Long? = null,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
) {
    val current: QueueRow? by lazy { queue.find { it.id == currentRowId } }

    /** The current song and what follows, in the order it will play. */
    val upcoming: List<QueueRow> by lazy {
        val order = PlayQueue(queue).order(shuffle)
        val index = order.indexOfFirst { it.id == currentRowId }.coerceAtLeast(0)
        order.drop(index) + if (repeat == RepeatMode.ALL) order.take(index) else emptyList()
    }
}

/** Something to tell the user once. */
sealed interface PlayerEvent {
    data class SongFailed(val path: String) : PlayerEvent

    /** A playlist started without [count] songs that are missing from the library. */
    data class SongsSkipped(val count: Int) : PlayerEvent

    /** No song of the playlist is in the library. The queue is unchanged. */
    data object NothingToPlay : PlayerEvent
}
