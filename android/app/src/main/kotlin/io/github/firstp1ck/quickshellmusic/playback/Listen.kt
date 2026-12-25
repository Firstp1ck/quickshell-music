package io.github.firstp1ck.quickshellmusic.playback

internal const val LISTEN_MS = 10_000L

/**
 * One listen of one queue row. It adds up the time during which sound plays, so pauses, buffering
 * and skipped parts add nothing.
 *
 * Every `now` comes from the same monotonic clock, in milliseconds.
 */
internal class Listen(
    val id: Long,
    val rowId: Long,
    val path: String,
    private var heardMs: Long = 0,
    var counted: Boolean = false,
) {
    private var playingSince: Long? = null

    fun setPlaying(playing: Boolean, now: Long) {
        heardMs = heardMs(now)
        playingSince = now.takeIf { playing }
    }

    fun heardMs(now: Long): Long = heardMs + (playingSince?.let { now - it } ?: 0)

    fun isDue(now: Long): Boolean = !counted && heardMs(now) >= LISTEN_MS
}
