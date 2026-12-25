package io.github.firstp1ck.quickshellmusic.playback

import android.content.ContentResolver
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import io.github.firstp1ck.quickshellmusic.data.PlaybackState
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import io.github.firstp1ck.quickshellmusic.library.LibraryRepository
import io.github.firstp1ck.quickshellmusic.playlists.PlaylistRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

internal const val SAVE_INTERVAL_MS = 15_000L

/** How long a playlist start holds up other commands while its files are tried. */
internal const val OPEN_FILES_MS = 2_000L

/** How long after that the files can still answer. */
internal const val OPEN_FILES_LATE_MS = 30_000L

/**
 * The one queue and the player that plays it. Use it on the main thread only.
 *
 * Commands run in the order they were given, also while an earlier one still reads the database.
 *
 * @param player plays the items of [songUri]. This class owns it and releases it.
 * @param scope runs on the main thread and ends with [release]
 * @param files opens the songs of a playlist before it replaces the queue
 * @param clock the clock of [player]
 */
@OptIn(UnstableApi::class)
internal class QueuePlayer(
    private val player: ExoPlayer,
    private val scope: CoroutineScope,
    private val library: LibraryRepository,
    private val playlists: PlaylistRepository,
    private val saved: QueueRepository,
    private val writer: PlaybackWriter,
    private val files: ContentResolver,
    private val clock: Clock = Clock.DEFAULT,
    private val random: Random = Random.Default,
) {
    private val turns = Mutex()
    private val timer = clock.createHandler(player.applicationLooper, null)
    private val mutableState = MutableStateFlow<PlayerState?>(null)
    private val waitingEvents = Channel<PlayerEvent>(capacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val mutableJumps = MutableStateFlow(0)

    private var released = false
    private var collection = 0L
    private var nextRowId = 1L
    private var listenId = 0L
    private var listen: Listen? = null
    private var shuffle = false
    private var repeat = RepeatMode.OFF
    private var queueUnsaved = false
    private var queue = PlayQueue()
        set(value) {
            field = value
            queueUnsaved = true
        }

    /** Number of the latest command. */
    private var asked = 0L

    /** Goes on with a playlist whose files did not open in time. The next command cancels it. */
    private var lateStart: Job? = null

    /**
     * What played before the current shuffle pass, see [PlaybackState.shuffleHistory]. The shuffle order
     * no longer knows it, because it is replaced for every pass.
     */
    private var history = emptyList<Long>()

    /** Rows that failed since a song last played. */
    private val failed = mutableSetOf<Long>()

    /** Null until the saved queue is loaded. */
    val state: StateFlow<PlayerState?> = mutableState.asStateFlow()

    /** Reaches one collector. What happens without one, as in the background, waits for the next. */
    val events: Flow<PlayerEvent> = waitingEvents.receiveAsFlow()

    /** Changes whenever the position does not simply continue. */
    val jumps: StateFlow<Int> = mutableJumps.asStateFlow()

    val positionMs: Long get() = player.currentPosition.coerceAtLeast(0)

    val current: QueueRow? get() = player.currentMediaItem?.let { queue[it.mediaId.toLong()] }

    init {
        player.addListener(Events())
    }

    /** Restores the saved queue, paused and without opening a file, and follows changes to another collection. */
    fun start() {
        // Waits for the service before this one, which may still be saving.
        command { show(writer.load()) }
        scope.launch {
            saved.collection.collect { chosen ->
                // Not a command of the user. The first answer names the collection that is already shown,
                // and can come after a tap on a playlist that waits for its files.
                inTurn {
                    if (chosen > collection) {
                        lateStart?.cancel()
                        show(writer.load())
                    }
                }
            }
        }
    }

    /** Saves the state and releases the player. */
    fun release() {
        if (state.value != null) save()
        released = true
        timer.removeCallbacksAndMessages(null)
        scope.cancel()
        player.release()
    }

    /**
     * Stops before the collection is replaced. Can be called from any thread.
     *
     * When it returns, every write is done. A later one belongs to the old collection and is refused.
     */
    suspend fun stopForFolderChange() = withContext(Dispatchers.Main) {
        turns.withLock {
            if (!released) {
                // Its file could still open before the new collection is there.
                lateStart?.cancel()
                halt()
                save()
                publish()
            }
            writer.flush()
        }
    }

    /** Returns when every command given before has finished or was cancelled, also a late playlist start. */
    suspend fun awaitCommands() {
        turns.withLock { }
        lateStart?.join()
    }

    /** Whether the user wants music now. Also true while a call or a slow file interrupts it. */
    val isWanted: Boolean get() = player.playWhenReady

    // Not a command of the user, so a playlist that still waits for its files can start.
    fun saveNow() = inTurn { save() }

    fun play() = command { if (current != null) playOn() }

    /** Silences the music at once, also while an earlier command still waits for a file. */
    fun pause() {
        if (!released) player.pause()
        // Again in turn, because an earlier command can start music.
        command { player.pause() }
    }

    /** @param rowId the row this was meant for. If another one is current by then, nothing happens. */
    fun seekTo(positionMs: Long, rowId: Long? = null) = command {
        if (rowId == null || rowId == current?.id) player.seekTo(positionMs)
    }

    /** Plays the next song. After the last one, playback ends unless a repeat mode is on. */
    fun next() = command {
        val row = current ?: return@command
        val next = queue.next(row.id, shuffle, wrap = repeat != RepeatMode.OFF)
        if (next == null) finish() else playRow(next)
    }

    /** Plays the previous song, or the first one again. */
    fun previous() = command {
        val row = current ?: return@command
        val passed = if (shuffle && row.id == history.lastOrNull()) {
            history.dropLastWhile { it == row.id || queue[it] == null }
        } else {
            emptyList()
        }
        val before = passed.lastOrNull()?.let { queue[it] }
        if (before != null) {
            history = passed
            queue = queue.bringBefore(row.id, before.id)
            applyShuffleOrder()
        }
        playRow(before ?: queue.previous(row.id, shuffle, wrap = repeat != RepeatMode.OFF) ?: row)
    }

    fun setShuffle(on: Boolean) = command {
        if (on == shuffle) return@command
        applyShuffle(on)
        history = emptyList()
        val row = current
        if (on && row != null) {
            queue = queue.reshuffled(row.id, random)
            applyShuffleOrder()
        }
        save()
    }

    fun setRepeat(mode: RepeatMode) = command {
        val ready = isNextPassReady
        applyRepeat(mode)
        if (!ready) prepareNextPass()
        save()
    }

    fun jumpTo(rowId: Long) = command { queue[rowId]?.let(::jump) }

    fun add(path: String) = command {
        append(path)
        save()
    }

    fun addAndPlay(path: String) = command { jump(append(path)) }

    fun playNext(path: String) = command {
        val id = nextRowId++
        queue = queue.insertAfter(current?.id, id, path)
        player.addMediaItem(queue.indexOf(id), item(id, path))
        applyShuffleOrder()
        save()
    }

    /** Does nothing for the current row. */
    fun moveNext(rowId: Long) = command {
        val row = current ?: return@command
        if (rowId == row.id || queue[rowId] == null) return@command
        val from = queue.indexOf(rowId)
        leaveHistory(rowId)
        queue = queue.moveAfter(row.id, rowId, shuffledAfter)
        player.moveMediaItem(from, queue.indexOf(rowId))
        applyShuffleOrder()
        save()
    }

    /** Removing the current row continues with the next one. */
    fun remove(rowId: Long) = command {
        if (queue[rowId] == null) return@command
        if (rowId == current?.id && queue.rows.size > 1) {
            val next = queue.next(rowId, shuffle, wrap = repeat != RepeatMode.OFF)
            if (next == null) finish() else seekToRow(next)
        }
        val index = queue.indexOf(rowId)
        val ready = isNextPassReady
        leaveHistory(rowId)
        queue = queue.remove(rowId)
        failed -= rowId
        player.removeMediaItem(index)
        if (queue.rows.isEmpty()) halt()
        applyShuffleOrder()
        if (!ready) prepareNextPass()
        save()
    }

    /**
     * Replaces the queue with a playlist and starts at [position], counted with missing songs.
     *
     * @param path the song the user saw there. If the playlist has another one there now, nothing happens.
     */
    fun playPlaylist(id: Long, position: Int = 0, path: String? = null) = startPlaylist {
        val paths = pathsOf(id)
        if (path != null && paths.getOrNull(position) != path) return@startPlaylist null
        PlaylistStart(paths, shuffled = false) { places ->
            // A missing song is skipped, so the next one that exists starts.
            places.indexOfFirst { it >= position }.takeIf { it >= 0 } ?: places.lastIndex
        }
    }

    /** Replaces the queue with a playlist in random order. */
    fun shufflePlaylist(id: Long) = startPlaylist {
        PlaylistStart(pathsOf(id), shuffled = true) { places -> random.nextInt(places.size) }
    }

    /** @param block gets the number of this command, see [asked] */
    private fun command(block: suspend (request: Long) -> Unit) {
        val request = ++asked
        lateStart?.cancel()
        inTurn { block(request) }
    }

    private fun inTurn(block: suspend () -> Unit) {
        scope.launch {
            turns.withLock {
                block()
                publish()
            }
        }
    }

    private suspend fun pathsOf(playlist: Long): List<String> =
        playlists.playlists.first().find { it.id == playlist }?.paths.orEmpty()

    /** @property first picks the first song from the places in [paths] whose songs exist */
    private class PlaylistStart(
        val paths: List<String>,
        val shuffled: Boolean,
        val first: (places: List<Int>) -> Int,
    )

    /**
     * The queue that a playlist becomes if one of its files opens.
     *
     * @property first null if no song of the playlist exists
     * @property found where the songs were when [opens] was asked
     */
    private class Attempt(
        val start: PlaylistStart,
        val queue: PlayQueue,
        val first: QueueRow?,
        val found: Map<String, Uri>,
        val opens: Deferred<Boolean>,
    )

    private suspend fun attempt(start: PlaylistStart): Attempt {
        val found = library.documentUris(start.paths)
        val songs = start.paths.withIndex().filter { it.value in found }
        if (songs.isEmpty()) return Attempt(start, PlayQueue(), null, found, CompletableDeferred(false))
        val rows = songs.mapIndexed { rank, song -> QueueRow(nextRowId++, song.value, rank) }
        val first = rows[start.first(songs.map { it.index })]
        val new = PlayQueue(rows).let { if (start.shuffled) it.reshuffled(first.id, random) else it }
        val order = new.order(start.shuffled)
        val place = order.indexOfFirst { it.id == first.id }
        val upcoming = order.drop(place) + if (repeat == RepeatMode.ALL) order.take(place) else emptyList()
        // A removed card or a lost permission makes every song unreadable. The player skips single ones.
        return Attempt(start, new, first, found, canOpenAny(upcoming.map { found.getValue(it.path) }.distinct()))
    }

    /** @param read gets the playlist, or null if there is nothing to start */
    private fun startPlaylist(read: suspend () -> PlaylistStart?) {
        // From the tap, because reading the playlist can take long, too.
        val end = SystemClock.elapsedRealtime() + OPEN_FILES_MS + OPEN_FILES_LATE_MS
        command { request ->
            val attempt = attempt(read() ?: return@command)
            val limit = minOf(OPEN_FILES_MS, end - SystemClock.elapsedRealtime())
            if (withTimeoutOrNull(limit) { conclude(attempt, attempt.opens.await()) } == true) return@command
            // The user has done something else since, which a late start would undo.
            if (request == asked) startLate(attempt, end) else attempt.opens.cancel()
        }
    }

    /**
     * The queue stays until a file has opened, and other commands go on meanwhile.
     *
     * One job with one deadline until the end, however often the folder moves. So the next command
     * can always cancel it, and [awaitCommands] sees it.
     *
     * @param end when to give up. Not a duration, because a busy database can delay this beyond any time limit.
     */
    private fun startLate(first: Attempt, end: Long) {
        lateStart = scope.launch {
            var attempt = first
            try {
                val concluded = withTimeoutOrNull(end - SystemClock.elapsedRealtime()) {
                    while (true) {
                        val opens = attempt.opens.await()
                        turns.withLock {
                            if (conclude(attempt, opens)) {
                                publish()
                                return@withTimeoutOrNull true
                            }
                            attempt = attempt(attempt.start)
                        }
                    }
                }
                if (concluded == null) waitingEvents.trySend(PlayerEvent.NothingToPlay)
            } finally {
                attempt.opens.cancel()
            }
        }
    }

    /** @return false if the folder has moved while the files were tried, so the answer means nothing */
    private suspend fun conclude(attempt: Attempt, opens: Boolean): Boolean {
        if (library.documentUris(attempt.start.paths) != attempt.found) return false
        if (opens) replaceQueue(attempt) else waitingEvents.trySend(PlayerEvent.NothingToPlay)
        return true
    }

    private fun replaceQueue(attempt: Attempt) {
        val rows = attempt.queue.rows
        history = emptyList()
        applyShuffle(attempt.start.shuffled)
        if (repeat == RepeatMode.ONE) applyRepeat(RepeatMode.OFF)
        // Directly before the player gets it, because changing a mode reports the current row.
        queue = attempt.queue
        player.setMediaItems(rows.map { item(it.id, it.path) }, queue.indexOf(checkNotNull(attempt.first).id), 0)
        applyShuffleOrder()
        prepareNextPass()
        playOn()
        save()
        val skipped = attempt.start.paths.size - rows.size
        if (skipped > 0) waitingEvents.trySend(PlayerEvent.SongsSkipped(skipped))
    }

    // Not a child of the wait, because a file provider that hangs cannot be interrupted.
    private fun canOpenAny(songs: List<Uri>): Deferred<Boolean> = scope.async(Dispatchers.IO) {
        songs.any {
            ensureActive()
            files.canOpen(it)
        }
    }

    /** Appends a song without saving. */
    private fun append(path: String): QueueRow {
        val id = nextRowId++
        queue = queue.append(id, path, beforeLast = isNextPassReady)
        player.addMediaItem(item(id, path))
        applyShuffleOrder()
        return checkNotNull(queue[id])
    }

    private fun jump(row: QueueRow) {
        val from = current
        if (from != null && from.id != row.id) {
            leaveHistory(row.id)
            queue = queue.bringForward(row.id, shuffledAfter)
            applyShuffleOrder()
        }
        playRow(row)
        save()
    }

    private fun playRow(row: QueueRow) {
        seekToRow(row)
        playOn()
    }

    private fun seekToRow(row: QueueRow) = player.seekTo(queue.indexOf(row.id), 0)

    private fun playOn() {
        failed.clear()
        player.prepare()
        player.play()
    }

    /** Stops where it is. Playing again opens the file again. */
    private fun halt() {
        player.pause()
        player.stop()
    }

    /** The queue is over. Playing again starts with its first song. */
    private fun finish() {
        halt()
        history = emptyList()
        seekToRow(queue.order(shuffle).first())
        // Also a new listen if the queue has only one song.
        startListen()
    }

    private fun applyShuffle(on: Boolean) {
        shuffle = on
        player.shuffleModeEnabled = on
    }

    private fun applyRepeat(mode: RepeatMode) {
        repeat = mode
        player.repeatMode = when (mode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
    }

    /** Media3 puts added songs at a random place, so this has to follow every edit. */
    private fun applyShuffleOrder() =
        player.setShuffleOrder(DefaultShuffleOrder(queue.shuffleOrder(), random.nextLong()))

    private val repeatsInNewOrder get() = shuffle && repeat == RepeatMode.ALL && queue.rows.size > 1

    /** Whether the last song of a pass is current. The rows before it are then the next pass. */
    private val isNextPassReady: Boolean
        get() = repeatsInNewOrder && queue.order(shuffle = true).last().id == current?.id

    /** The row that a queued song to play next follows in the shuffle order, or null for the first place. */
    private val shuffledAfter: Long? get() = current?.id?.takeUnless { isNextPassReady }

    /**
     * Repeats a shuffled queue in a new order each time. It is decided when the last song starts, so
     * that the player can open the next one early.
     */
    private fun prepareNextPass() {
        if (!isNextPassReady) return
        val last = checkNotNull(current).id
        val pass = queue.order(shuffle = true).map { it.id }
        val start = history.lastOrNull()?.let(pass::indexOf)?.takeIf { it >= 0 } ?: 0
        history = (history.dropLast(1) + pass.drop(start)).takeLast(pass.size)
        queue = queue.nextPass(last, random)
        applyShuffleOrder()
    }

    private fun beginPassAfter(previousRowId: Long?) {
        val order = queue.order(shuffle = true)
        val first = order.firstOrNull()?.id ?: return
        if (previousRowId != order.last().id || current?.id != first) return
        if (!repeatsInNewOrder) {
            // The same order again, so it knows what played before.
            history = emptyList()
            return
        }
        history = history + first
        queue = queue.beginPass(random)
        applyShuffleOrder()
    }

    /** Must run before a row gets another place in the shuffle order. The row after it then takes over. */
    private fun leaveHistory(rowId: Long) {
        if (rowId != history.lastOrNull()) return
        val after = queue.next(rowId, shuffle = true, wrap = false)
        history = if (after == null) emptyList() else history.dropLast(1) + after.id
    }

    private fun failSong(row: QueueRow) {
        failed += row.id
        waitingEvents.trySend(PlayerEvent.SongFailed(row.path))
        if (!player.playWhenReady || repeat == RepeatMode.ONE || queue.rows.all { it.id in failed }) {
            halt()
            return
        }
        val next = queue.next(row.id, shuffle, wrap = repeat == RepeatMode.ALL)
        if (next == null) {
            finish()
        } else {
            seekToRow(next)
            player.prepare()
        }
    }

    private fun startListen() {
        countIfDue()
        val previousRowId = listen?.rowId
        listen = current?.let { Listen(++listenId, it.id, it.path) }
        listen?.setPlaying(player.isPlaying, now())
        beginPassAfter(previousRowId)
        prepareNextPass()
        save()
        schedule()
    }

    private fun countIfDue() {
        val due = listen?.takeIf { it.isDue(now()) } ?: return
        due.counted = true
        save(CountedPlay(due.path, clock.currentTimeMillis(), snapshot()))
    }

    private fun schedule() {
        timer.removeCallbacksAndMessages(null)
        if (!player.isPlaying) return
        val open = listen?.takeIf { !it.counted }
        if (open != null) timer.postDelayed(::onCountTimer, (LISTEN_MS - open.heardMs(now())).coerceAtLeast(0))
        timer.postDelayed(::onSaveTimer, SAVE_INTERVAL_MS)
    }

    private fun onCountTimer() {
        countIfDue()
        // Handlers use another clock, which can be a moment ahead.
        if (listen?.counted == false) schedule()
    }

    private fun onSaveTimer() {
        save()
        timer.postDelayed(::onSaveTimer, SAVE_INTERVAL_MS)
    }

    private fun now() = clock.elapsedRealtime()

    private fun snapshot() = PlaybackState(
        currentRowId = listen?.rowId?.takeIf { queue[it] != null },
        positionMs = positionMs,
        shuffle = shuffle,
        repeat = repeat,
        listenId = listenId,
        listenedMs = listen?.heardMs(now()) ?: 0,
        counted = listen?.counted ?: false,
        shuffleHistory = history,
    )

    private fun save(play: CountedPlay? = null) {
        writer.submit(Save(collection, queue.rows, snapshot(), queueUnsaved, play))
        queueUnsaved = false
    }

    private fun show(new: SavedQueue) {
        halt()
        applyShuffle(new.state.shuffle)
        applyRepeat(new.state.repeat)
        collection = new.collection
        nextRowId = maxOf(nextRowId, new.nextRowId)
        queue = PlayQueue(new.rows)
        queueUnsaved = false
        failed.clear()
        history = new.state.shuffleHistory
        listenId = new.state.listenId
        val row = new.state.currentRowId?.let { queue[it] }
        // Set before the player reports the row, so that restoring it is not a new listen.
        listen = row?.let { Listen(listenId, it.id, it.path, new.state.listenedMs, new.state.counted) }
        player.setMediaItems(
            new.rows.map { item(it.id, it.path) },
            row?.let { queue.indexOf(it.id) } ?: 0,
            if (row == null) 0 else new.state.positionMs,
        )
        applyShuffleOrder()
    }

    private fun publish() {
        val playing = !Util.shouldShowPlayButton(player)
        mutableState.value = PlayerState(
            queue = queue.rows,
            currentRowId = current?.id,
            playing = playing,
            buffering = playing && player.playbackState == Player.STATE_BUFFERING,
            durationMs = player.duration.takeIf { it != C.TIME_UNSET },
            shuffle = shuffle,
            repeat = repeat,
        )
    }

    private inner class Events : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val sameRow = current?.id == listen?.rowId
            if (!sameRow || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) startListen()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) failed.clear()
            listen?.setPlaying(isPlaying, now())
            countIfDue()
            if (!isPlaying) save()
            schedule()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            mutableJumps.value++
            // A seek to another row is saved once its listen has started.
            if (reason == Player.DISCONTINUITY_REASON_SEEK && current?.id == listen?.rowId) save()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && queue.rows.isNotEmpty()) finish()
        }

        override fun onPlayerError(error: PlaybackException) {
            (rowOf(error) ?: current)?.let(::failSong)
        }

        /** Without a decoder for the file, Media3 would "play" silence until its end. */
        override fun onTracksChanged(tracks: Tracks) {
            if (!tracks.isEmpty && !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) current?.let(::failSong)
        }

        override fun onEvents(player: Player, events: Player.Events) {
            // Nothing to show before the saved queue is there.
            if (state.value != null) publish()
        }

        private fun rowOf(error: PlaybackException): QueueRow? {
            val period = (error as? ExoPlaybackException)?.mediaPeriodId?.periodUid ?: return null
            val timeline = player.currentTimeline
            val index = timeline.getIndexOfPeriod(period)
            if (index == C.INDEX_UNSET) return null
            return queue.rows.getOrNull(timeline.getPeriod(index, Timeline.Period()).windowIndex)
        }
    }
}

private const val SONG_SCHEME = "song"

private fun item(id: Long, path: String): MediaItem =
    MediaItem.Builder().setMediaId(id.toString()).setUri(songUri(path)).build()

/** Names a song by path. The player looks up the file only when it opens it. */
internal fun songUri(path: String): Uri = Uri.fromParts(SONG_SCHEME, path, null)

internal fun songPath(uri: Uri): String = requireNotNull(uri.schemeSpecificPart)
