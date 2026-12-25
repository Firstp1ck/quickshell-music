package io.github.firstp1ck.quickshellmusic.playback

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

private const val TICK_MS = 500L

/**
 * The screen's access to the player. Use it on the main thread.
 *
 * Call [connect] when the screen becomes visible and [disconnect] when it no longer is. Music that
 * plays continues without it. Commands given while connecting run as soon as the service is there.
 * Without a connection they do nothing.
 */
class PlaybackClient(context: Context) {
    private val context = context.applicationContext
    private val mutableState = MutableStateFlow<PlayerState?>(null)
    private val mutableEvents = MutableSharedFlow<PlayerEvent>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val player = MutableStateFlow<QueuePlayer?>(null)
    private val waiting = mutableListOf<QueuePlayer.() -> Unit>()
    private var connection: Connection? = null

    /** Null until the saved queue is loaded. Keeps its last value until the next connection has a newer one. */
    val state: StateFlow<PlayerState?> = mutableState.asStateFlow()

    /** What happens while nobody collects is dropped. */
    val events: SharedFlow<PlayerEvent> = mutableEvents.asSharedFlow()

    /** The song position in milliseconds. It ticks only while it is collected and music plays. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val positionMs: Flow<Long> = player.flatMapLatest { player ->
        if (player == null) return@flatMapLatest emptyFlow()
        val playing = player.state.map { it?.playing == true }.distinctUntilChanged()
        combine(playing, player.jumps) { isPlaying, _ -> isPlaying }.transformLatest { isPlaying ->
            do {
                emit(player.positionMs)
                delay(TICK_MS)
            } while (isPlaying)
        }
    }

    fun connect() {
        if (connection != null) return
        val new = Connection()
        connection = new
        val intent = Intent(context, PlaybackService::class.java).setAction(PlaybackService.ACTION_BIND_SCREEN)
        context.bindService(intent, new, Context.BIND_AUTO_CREATE)
    }

    fun disconnect() {
        val old = connection ?: return
        connection = null
        old.scope.cancel()
        player.value = null
        waiting.clear()
        context.unbindService(old)
    }

    fun play() = send { play() }

    fun pause() = send { pause() }

    /** With the last song and repeat off, playback ends and the queue returns to its first song. */
    fun next() = send { next() }

    fun previous() = send { previous() }

    fun seekTo(positionMs: Long) = send { seekTo(positionMs) }

    fun setShuffle(on: Boolean) = send { setShuffle(on) }

    fun setRepeat(mode: RepeatMode) = send { setRepeat(mode) }

    /** Plays a queued row. */
    fun jumpTo(rowId: Long) = send { jumpTo(rowId) }

    /** Queues a song at the end. */
    fun add(path: String) = send { add(path) }

    /** Queues a song at the end and plays it now. */
    fun addAndPlay(path: String) = send { addAndPlay(path) }

    /** Queues a song directly after the current one. */
    fun playNext(path: String) = send { playNext(path) }

    /** Moves a queued row directly after the current one. Does nothing for the current row. */
    fun moveNext(rowId: Long) = send { moveNext(rowId) }

    fun remove(rowId: Long) = send { remove(rowId) }

    /** @param position the row's place in the playlist, counted with missing songs */
    fun playPlaylist(id: Long, position: Int = 0) = send { playPlaylist(id, position) }

    fun shufflePlaylist(id: Long) = send { shufflePlaylist(id) }

    private fun send(command: QueuePlayer.() -> Unit) {
        val connected = player.value
        if (connected != null) connected.command() else if (connection != null) waiting += command
    }

    private inner class Connection : ServiceConnection {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            // The answer to an earlier connect() can arrive after disconnect().
            if (connection !== this) return
            val queue = (service as PlaybackService.LocalBinder).queue
            player.value = queue
            scope.launch { queue.state.filterNotNull().collect { mutableState.value = it } }
            scope.launch { queue.events.collect { mutableEvents.emit(it) } }
            waiting.forEach { queue.it() }
            waiting.clear()
        }

        // The service runs in this process, so it cannot end while the screen is bound to it.
        override fun onServiceDisconnected(name: ComponentName) = Unit
    }
}
