package io.github.firstp1ck.quickshellmusic.playback

import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowMediaSession

/** Keeps everything the system's media session was given since [forget]. */
@Implements(MediaSession::class)
class RecordedMediaSession : ShadowMediaSession() {
    @Implementation
    fun setMetadata(value: MediaMetadata?) {
        metadata += value
    }

    @Implementation
    fun setQueue(value: List<MediaSession.QueueItem>?) {
        queues += value
    }

    @Implementation
    fun setPlaybackState(value: PlaybackState?) {
        states += value
    }

    companion object {
        val metadata = mutableListOf<MediaMetadata?>()
        val queues = mutableListOf<List<MediaSession.QueueItem>?>()
        val states = mutableListOf<PlaybackState?>()

        fun forget() {
            metadata.clear()
            queues.clear()
            states.clear()
        }
    }
}
