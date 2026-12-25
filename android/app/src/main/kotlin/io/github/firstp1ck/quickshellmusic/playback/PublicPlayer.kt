package io.github.firstp1ck.quickshellmusic.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.MediaSession.ConnectionResult.AcceptedResultBuilder
import androidx.media3.session.SessionCommands
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.firstp1ck.quickshellmusic.library.LibraryRepository
import io.github.firstp1ck.quickshellmusic.library.Song
import io.github.firstp1ck.quickshellmusic.library.fallbackTitle
import io.github.firstp1ck.quickshellmusic.library.isPrivatePath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * What the notification, the lock screen, Bluetooth and other apps see and control.
 *
 * It holds the current song as its only item, so the queue cannot leak through any channel. Its
 * state is put together from single allowed values and never copied, because Media3 fills gaps with
 * the tags and the cover inside the file.
 */
@OptIn(UnstableApi::class)
internal class PublicPlayer(
    player: ExoPlayer,
    private val queue: QueuePlayer,
    private val library: LibraryRepository,
    scope: CoroutineScope,
    private val privateTitle: String,
) : ForwardingSimpleBasePlayer(player) {
    private var details: Song? = null

    init {
        scope.launch {
            currentSong().collect {
                details = it
                invalidateState()
            }
        }
    }

    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    private fun currentSong() = queue.state.map { it?.current?.path }.distinctUntilChanged().flatMapLatest { path ->
        if (path == null) flowOf(null) else library.songs.map { songs -> songs.find { it.path == path } }
    }.distinctUntilChanged()

    override fun getState(): State {
        val all = super.getState()
        val row = queue.current
        val state = State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlayWhenReady(all.playWhenReady, all.playWhenReadyChangeReason)
            .setPlaybackSuppressionReason(all.playbackSuppressionReason)
            .setAudioAttributes(all.audioAttributes)
        // An empty player cannot be loading or ready.
        if (row == null) return state.build()
        val metadata = metadata(row.path)
        val item = MediaItemData.Builder(row.id)
            .setMediaItem(MediaItem.Builder().setMediaId(row.id.toString()).setMediaMetadata(metadata).build())
            .setMediaMetadata(metadata)
            .setDurationUs(Util.msToUs(player.duration))
            .setIsSeekable(true)
            .build()
        state.setPlaylist(listOf(item))
            .setCurrentMediaItemIndex(0)
            .setPlaybackState(all.playbackState)
            .setIsLoading(all.isLoading && all.playbackState != Player.STATE_IDLE)
            .setContentPositionMs(all.contentPositionMsSupplier)
            .setContentBufferedPositionMs(all.contentBufferedPositionMsSupplier)
            .setTotalBufferedDurationMs(all.totalBufferedDurationMsSupplier)
        if (all.hasPositionDiscontinuity) {
            state.setPositionDiscontinuity(all.positionDiscontinuityReason, all.discontinuityPositionMs)
        }
        return state.build()
    }

    private fun metadata(path: String): MediaMetadata {
        val text = MediaMetadata.Builder()
        if (isPrivatePath(path)) return text.setTitle(privateTitle).build()
        val song = details?.takeIf { it.path == path }
        return text.setTitle(song?.title ?: fallbackTitle(path))
            .setArtist(song?.artist?.ifEmpty { null })
            .setAlbumTitle(song?.album?.ifEmpty { null })
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) queue.play() else queue.pause()
        return Futures.immediateVoidFuture()
    }

    // This player has a single item, so only the command tells where to go.
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT -> queue.next()
            Player.COMMAND_SEEK_TO_PREVIOUS -> queue.previous()
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM ->
                queue.seekTo(if (positionMs == C.TIME_UNSET) 0 else positionMs)
            else -> Unit // Not offered.
        }
        return Futures.immediateVoidFuture()
    }

    companion object {
        val COMMANDS: Player.Commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_METADATA,
            )
            .build()
    }
}

/** Everyone who connects gets the same few commands. The app's own screen uses [PlaybackClient]. */
@OptIn(UnstableApi::class)
internal object PublicAccess : MediaSession.Callback {
    override fun onConnectAsync(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): ListenableFuture<ConnectionResult> = Futures.immediateFuture(
        AcceptedResultBuilder()
            .setAvailablePlayerCommands(PublicPlayer.COMMANDS)
            .setAvailableSessionCommands(SessionCommands.EMPTY)
            .build(),
    )
}
