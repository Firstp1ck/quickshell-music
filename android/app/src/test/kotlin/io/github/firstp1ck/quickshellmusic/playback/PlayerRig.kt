package io.github.firstp1ck.quickshellmusic.playback

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.MediaClock
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import io.github.firstp1ck.quickshellmusic.TestApp
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.read
import io.github.firstp1ck.quickshellmusic.test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Shadows.shadowOf
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import kotlin.random.nextInt

/** The real player with generated songs, the real database, and a clock that only [listen] moves. */
@OptIn(UnstableApi::class)
class PlayerRig(
    val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs(),
) : ExternalResource() {
    val app = TestApp()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var clock = newClock(START)
    private lateinit var main: CoroutineScope
    private lateinit var writer: PlaybackWriter
    internal lateinit var player: ExoPlayer
    internal lateinit var queue: QueuePlayer
    lateinit var tree: Uri

    /** Decides the shuffle orders of the next service. */
    var random = Random(4)

    val events = mutableListOf<PlayerEvent>()
    val state: PlayerState get() = checkNotNull(queue.state.value)
    val currentPath: String? get() = state.current?.path

    /** What will play, starting with the current song. */
    val upcoming: List<String> get() = state.upcoming.map { it.path }
    val queued: List<String> get() = state.queue.map { it.path }

    fun row(path: String): Long = state.queue.single { it.path == path }.id

    override fun apply(base: Statement, description: Description): Statement =
        RuleChain.outerRule(codecs)
            .around(app)
            .apply(super.apply(base, description), description)

    override fun before() {
        writer = newWriter()
        startService()
    }

    private fun newWriter() = PlaybackWriter(scope, app.database, app.queue, app.history)

    override fun after() {
        queue.release()
        replaceClock()
        settle()
        scope.cancel()
    }

    /** A message that a released player never handles would block its clock. */
    private fun replaceClock() {
        clock = newClock(clock.elapsedRealtime())
    }

    private fun startService(whileStarting: QueuePlayer.() -> Unit = {}) {
        replaceClock()
        main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        player = songPlayer(app.context, app.library, clock, timedByClock(app.context))
        queue = QueuePlayer(player, main, app.library, app.playlists, app.queue, writer, app.context.contentResolver, clock, random)
        val current = queue
        app.stopPlayback = { current.stopForFolderChange() }
        main.launch { current.events.collect { events += it } }
        queue.start()
        queue.whileStarting()
        until { queue.state.value != null }
    }

    /**
     * Ends the service in the normal way and starts the next one.
     *
     * @param whileStarting gives commands before the new service has read anything
     */
    internal fun restart(whileStarting: QueuePlayer.() -> Unit = {}, whileStopped: () -> Unit = {}) {
        queue.release()
        whileStopped()
        startService(whileStarting)
    }

    /** Continues from what is stored right now, as after a sudden end of the process. */
    fun crash() {
        settle()
        writer = newWriter()
        main.cancel()
        val dead = player
        startService()
        dead.release()
    }

    /** Chooses a folder with these songs. The length is in seconds, and null is a broken file. */
    fun songs(vararg songs: Pair<String, Int?>) {
        test {
            tree = app.documents.root("music")
            songs.forEach { (path, seconds) -> addFile(tree, path, seconds) }
        }
        choose(tree)
    }

    fun songs(vararg paths: String) = songs(*paths.map { it to 60 }.toTypedArray())

    fun addFile(tree: Uri, path: String, seconds: Int?) {
        app.documents.file(tree, path).content = if (seconds == null) "broken".toByteArray() else wav(seconds)
    }

    fun choose(tree: Uri, collection: NewFolder = NewFolder.SAME_COLLECTION) {
        inBackground { app.choose(tree, collection) }
    }

    /** Runs what may wait for the main thread. */
    fun inBackground(block: suspend () -> Unit) {
        var failure: Throwable? = null
        var done = false
        scope.launch {
            try {
                block()
            } catch (e: Throwable) {
                failure = e
            }
            done = true
        }
        until { done }
        failure?.let { throw it }
        settle()
    }

    fun playlist(vararg paths: String): Long = read {
        app.playlists.create("mix", paths.toList())
        app.playlists.playlists.first().single().id
    }

    /** Runs a command and waits until its song plays. */
    internal fun andPlay(command: QueuePlayer.() -> Unit) {
        queue.command()
        settle()
        until {
            // The player may have started already without the main thread knowing it yet.
            if (!player.isPlaying) handleMessages()
            // A player that waits for its file looks again after a while.
            if (!player.isPlaying) clock.advanceTime(10)
            player.isPlaying
        }
        settle()
    }

    internal fun andSettle(command: QueuePlayer.() -> Unit) {
        queue.command()
        settle()
    }

    /** Lets time pass. Music that is ready plays. */
    fun listen(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(left, 100)
            clock.advanceTime(step)
            left -= step
            handleMessages()
        }
        settle()
    }

    /** Lets time pass without the main thread noticing anything yet. */
    fun listenWhileBusy(ms: Long) = clock.advanceTime(ms)

    /** Makes every insert into these tables fail while [block] runs. */
    fun withFullDisk(vararg tables: String, block: () -> Unit) {
        val database = app.database.openHelper.writableDatabase
        for (table in tables) {
            database.execSQL("CREATE TRIGGER no_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(FAIL, 'disk full'); END")
        }
        block()
        for (table in tables) database.execSQL("DROP TRIGGER no_$table")
    }

    /** Lets time pass until [condition] holds. */
    fun listenUntil(limitMs: Long = 120_000, condition: () -> Boolean) {
        var left = limitMs
        while (!condition()) {
            check(left > 0) { "It did not happen within the time" }
            listen(100)
            left -= 100
        }
    }

    /** Waits until everything that was started is handled and written. The clock stands still. */
    fun settle() {
        handleMessages()
        test { writer.flush() }
        handleMessages()
        checkPlayerFollowsQueue()
    }

    private fun checkPlayerFollowsQueue() {
        val state = queue.state.value ?: return
        val timeline = player.currentTimeline
        val order = generateSequence(timeline.getFirstWindowIndex(state.shuffle)) {
            timeline.getNextWindowIndex(it, Player.REPEAT_MODE_OFF, state.shuffle)
        }.takeWhile { it != C.INDEX_UNSET }.map { player.getMediaItemAt(it).mediaId.toLong() }.toList()
        assertEquals(PlayQueue(state.queue).order(state.shuffle).map { it.id }, order)
        assertEquals(state.currentRowId?.toString(), player.currentMediaItem?.mediaId)
    }

    // The clock hands out all messages of all threads in order, so a late one marks the end.
    private fun handleMessages() = repeat(3) {
        var reached = false
        clock.createHandler(Looper.getMainLooper(), null).post { reached = true }
        until { reached }
    }

    fun until(condition: () -> Boolean) = untilOnMain(condition)

    fun plays(path: String): Int = read { app.library.songs.first().single { it.path == path }.plays }

    fun recent(): List<String> = read { app.history.recent.first().map { it.path } }

    fun stored(): SavedQueue = read { app.queue.load() }

    private fun newClock(now: Long) = FakeClock(now, /* isAutoAdvancing = */ false)

    companion object {
        const val START = 1_700_000_000_000

        /** Quiet noise of an exact length. */
        fun wav(seconds: Int): ByteArray {
            val rate = 8_000
            val size = seconds * rate
            val samples = ByteArray(size) { (128 + Random.nextInt(-2..2)).toByte() }
            return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate).putShort(1).putShort(8)
                .put("data".toByteArray()).putInt(size).put(samples).array()
        }
    }
}

/**
 * Robolectric's sound output plays a whole song at once, so the player's own clock sets the pace.
 *
 * Sound is handed over shortly before it is due, as with a real output. Otherwise the output could
 * take everything that is loaded while the player loads no more, and both would wait forever.
 */
@OptIn(UnstableApi::class)
fun timedByClock(context: Context) = RenderersFactory { handler, _, audio, _, _ ->
    val renderer = object : MediaCodecAudioRenderer(context, MediaCodecSelector.DEFAULT, handler, audio) {
        private var soundWaits = false

        override fun getMediaClock(): MediaClock? = null

        override fun isReady(): Boolean = soundWaits || super.isReady()

        override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) {
            soundWaits = false
            super.onPositionReset(positionUs, joining, sampleStreamIsResetToKeyFrame)
        }

        override fun onDisabled() {
            soundWaits = false
            super.onDisabled()
        }

        override fun processOutputBuffer(
            positionUs: Long,
            elapsedRealtimeUs: Long,
            codec: MediaCodecAdapter?,
            buffer: ByteBuffer?,
            bufferIndex: Int,
            bufferFlags: Int,
            sampleCount: Int,
            bufferPresentationTimeUs: Long,
            isDecodeOnlyBuffer: Boolean,
            isLastBuffer: Boolean,
            format: Format,
        ): Boolean {
            soundWaits = bufferPresentationTimeUs > positionUs + 500_000
            return !soundWaits && super.processOutputBuffer(
                positionUs, elapsedRealtimeUs, codec, buffer, bufferIndex, bufferFlags, sampleCount,
                bufferPresentationTimeUs, isDecodeOnlyBuffer, isLastBuffer, format,
            )
        }
    }
    arrayOf(renderer)
}

/** Runs the main thread until [condition] holds. */
fun untilOnMain(condition: () -> Boolean) {
    val deadline = System.nanoTime() + 10_000_000_000
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        check(System.nanoTime() < deadline) { "It did not happen within 10 seconds" }
        Thread.sleep(1)
    }
}
