package io.github.firstp1ck.quickshellmusic.playback

import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.lifecycle.Lifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSessionService
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import io.github.firstp1ck.quickshellmusic.FakeDocuments
import io.github.firstp1ck.quickshellmusic.MusicApp
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.awaitOrFail
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.read
import io.github.firstp1ck.quickshellmusic.test
import io.github.firstp1ck.quickshellmusic.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.io.FileNotFoundException
import java.time.Duration
import java.util.concurrent.CountDownLatch

/** The service as Android runs it, and the screen's connection to it. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [RecordedMediaSession::class])
class PlaybackServiceTest {
    @get:Rule
    val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val app = ApplicationProvider.getApplicationContext<Application>() as MusicApp
    private val documents = FakeDocuments.install()
    private lateinit var tree: Uri
    private lateinit var controller: ServiceController<PlaybackService>
    private lateinit var client: PlaybackClient
    private val service: PlaybackService get() = controller.get()

    @Before
    fun prepare() {
        RecordedMediaSession.forget()
        test {
            tree = documents.root("music")
            for (path in listOf("A.mp3", "B.mp3", ".NSFW/secret.mp3")) {
                documents.file(tree, path).content = PlayerRig.wav(60)
            }
            assertNull(app.folder.choose(tree, NewFolder.SAME_COLLECTION))
            app.scanner.start().await()
        }
        startService()
        client = PlaybackClient(app)
        client.connect()
        until { client.state.value != null }
    }

    @After
    fun end() {
        client.disconnect()
        // A destroyed service cannot be destroyed again, and some tests end it themselves.
        if (service.lifecycle.currentState != Lifecycle.State.DESTROYED) controller.destroy()
    }

    private fun startService() {
        controller = Robolectric.buildService(PlaybackService::class.java).create()
        val intent = Intent(app, PlaybackService::class.java).setAction(PlaybackService.ACTION_BIND_SCREEN)
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, PlaybackService::class.java),
            service.onBind(intent),
        )
    }

    /** Lets time pass, also for the player, until [condition] holds. */
    private fun until(condition: () -> Boolean) = untilOnMain {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        condition()
    }

    /** Robolectric plays a song at once, so only a loop keeps playing. */
    private fun play(path: String) {
        client.setRepeat(RepeatMode.ALL)
        client.addAndPlay(path)
        until { client.state.value!!.let { it.playing && !it.buffering } }
    }

    private val notification: Notification? get() = shadowOf(service as Service).lastForegroundNotification

    @Test
    fun `the manifest allows music in the background`() {
        val info = app.packageManager.getServiceInfo(ComponentName(app, PlaybackService::class.java), 0)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, info.foregroundServiceType)
        val requested = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        for (name in listOf("FOREGROUND_SERVICE", "FOREGROUND_SERVICE_MEDIA_PLAYBACK", "WAKE_LOCK")) {
            assertTrue(name, "android.permission.$name" in requested.requestedPermissions!!)
        }
        assertEquals(
            emptyList<Any>(),
            app.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(app.packageName), 0),
        )
    }

    @Test
    fun `the notification of a private song names nothing and opens the app`() {
        play(".NSFW/secret.mp3")
        until { notification != null }
        val shown = notification!!
        assertEquals("Private track", shown.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertNull(shown.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(shown.getLargeIcon())
        assertEquals(R.drawable.ic_notification, shown.smallIcon.resId)
        assertFalse("secret" in shown.toString() + shown.extras)
        assertEquals(
            ComponentName(app, MainActivity::class.java),
            shadowOf(shown.contentIntent).savedIntent.component,
        )
        assertTrue(RecordedMediaSession.queues.all { it.isNullOrEmpty() })
    }

    @Test
    fun `a restored queue neither plays nor shows a notification`() {
        client.add("A.mp3")
        client.add("B.mp3")
        until { client.state.value!!.queue.size == 2 }
        client.disconnect()
        controller.destroy()
        shadowOf(app).clearStartedServices()

        startService()
        client.connect()
        assertEquals("The screen keeps its list while connecting", 2, client.state.value!!.queue.size)
        val fresh = PlaybackClient(app)
        fresh.connect()
        until { fresh.state.value?.queue?.size == 2 }
        fresh.disconnect()
        repeat(50) { until { true } }
        assertFalse(client.state.value!!.playing)
        assertNull(notification)
        // Robolectric lists connections here as well.
        val started = generateSequence { shadowOf(app).nextStartedService }.map { it.action }.toSet()
        assertEquals(setOf(PlaybackService.ACTION_BIND_SCREEN), started)
    }

    @Test
    fun `swiping the app away ends the service only when nothing plays`() {
        play("A.mp3")
        until { notification != null }
        service.onTaskRemoved(null)
        assertFalse(shadowOf(service as Service).isStoppedBySelf)
        assertTrue(client.state.value!!.playing)

        client.pause()
        until { !client.state.value!!.playing }
        val position = read { client.positionMs.first() }
        service.onTaskRemoved(null)
        assertTrue(shadowOf(service as Service).isStoppedBySelf)
        read { app.playbackWriter.flush() }
        assertEquals(position, read { app.queue.load() }.state.positionMs)
    }

    @Test
    fun `the service stops the music before another collection is chosen`() {
        play("A.mp3")
        val other = documents.root("other")
        documents.file(other, "C.mp3")
        var choice: Job? = null
        choice = CoroutineScope(Dispatchers.IO).launch {
            assertNull(app.folder.choose(other, NewFolder.DIFFERENT_COLLECTION))
        }
        until { choice.isCompleted }
        assertFalse(choice.isCancelled)
        until { client.state.value!!.queue.isEmpty() }
        assertFalse(client.state.value!!.playing)

        val whileRunning = app.stopPlayback
        client.disconnect()
        controller.destroy()
        assertTrue(app.stopPlayback !== whileRunning)
        // Without a service there is nothing to stop, and nothing to wait for.
        test { app.stopPlayback() }
    }

    @Test
    fun `an unknown caller cannot reach the player through the screen's connection`() {
        val session = service.onBind(Intent(MediaSessionService.SERVICE_INTERFACE))
        assertNotNull(session)
        assertFalse(session is PlaybackService.LocalBinder)
    }

    @Test
    fun `commands given while connecting run, and none run without a connection`() {
        val late = PlaybackClient(app)
        late.add("A.mp3")
        late.connect()
        late.add("B.mp3")
        until { late.state.value?.queue?.size == 1 }
        assertEquals("B.mp3", late.state.value!!.current!!.path)
        late.disconnect()
        late.add("A.mp3")
        repeat(20) { until { true } }
        assertEquals(1, client.state.value!!.queue.size)
        assertEquals(1, late.state.value!!.queue.size)
        assertEquals(1, shadowOf(app).unboundServiceConnections.size)
    }

    @Test
    fun `the position ticks only while music plays and somebody looks`() {
        val ticks = mutableListOf<Long>()
        fun collect() = CoroutineScope(Dispatchers.Main).launch { client.positionMs.collect { ticks += it } }
        play("A.mp3")
        val looking = collect()
        until { ticks.size >= 5 }
        looking.cancel()
        val seen = ticks.size
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertEquals(seen, ticks.size)

        client.pause()
        until { !client.state.value!!.playing }
        val paused = collect()
        until { ticks.size > seen }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertEquals(seen + 1, ticks.size)
        client.seekTo(12_000, client.state.value!!.currentRowId)
        until { ticks.last() == 12_000L }
        client.disconnect()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertEquals(12_000L, ticks.last())
        paused.cancel()
    }

    @Test
    fun `events reach the screen`() {
        val events = mutableListOf<PlayerEvent>()
        val collecting = CoroutineScope(Dispatchers.Main).launch { client.events.collect { events += it } }
        until { true }
        client.playPlaylist(99)
        until { events.isNotEmpty() }
        assertEquals(listOf<PlayerEvent>(PlayerEvent.NothingToPlay), events)
        collecting.cancel()
    }

    @Test
    fun `a song that failed in the background is reported when the screen returns`() {
        play("A.mp3")
        client.disconnect()
        until { released == 1 }
        documents.onOpen = { throw FileNotFoundException() }
        val intent = Intent(app, PlaybackService::class.java).setAction(PlaybackService.ACTION_BIND_SCREEN)
        val queue = (service.onBind(intent) as PlaybackService.LocalBinder).queue
        queue.addAndPlay("B.mp3")
        until { queue.current?.path == "B.mp3" }
        // It stops once it has given up on every song.
        until { !queue.isWanted }

        val events = mutableListOf<PlayerEvent>()
        val collecting = CoroutineScope(Dispatchers.Main).launch { client.events.collect { events += it } }
        until { true }
        client.connect()
        until { PlayerEvent.SongFailed("B.mp3") in events }
        client.disconnect()
        until { released == 2 }
        val seen = events.size
        client.connect()
        repeat(20) { until { true } }
        assertEquals("Every message comes once", seen, events.size)
        collecting.cancel()
    }

    private val released: Int get() = shadowOf(app).unboundServiceConnections.size

    /** Holds every file open until the result is counted down. */
    private fun slowFiles() = CountDownLatch(1).also { opened -> documents.onOpen = { opened.awaitOrFail() } }

    private fun playlist(vararg paths: String): Long = read {
        app.playlists.create("mix", paths.toList())
        app.playlists.playlists.first().single().id
    }

    @Test
    fun `a slow command still finishes after the screen has gone`() {
        val id = playlist("A.mp3", "B.mp3")
        client.setRepeat(RepeatMode.ALL)
        val opened = slowFiles()
        client.playPlaylist(id)
        client.disconnect()
        repeat(50) { until { true } }
        assertEquals(0, released)

        // The screen returns meanwhile.
        client.connect()
        client.add("A.mp3")
        opened.countDown()
        until { released == 1 }
        until { client.state.value!!.queue.size == 3 }
        assertTrue(client.state.value!!.playing)
        client.disconnect()
        until { released == 2 }
    }

    @Test
    fun `a playlist that starts late still starts after the screen has gone`() {
        val id = playlist("A.mp3", "B.mp3")
        client.setRepeat(RepeatMode.ALL)
        val opened = slowFiles()
        documents.opened.clear()
        client.playPlaylist(id)
        client.disconnect()
        until { documents.opened.isNotEmpty() }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OPEN_FILES_MS + 1_000))
        repeat(20) { until { true } }
        assertEquals("Still needed", 0, released)
        opened.countDown()
        until { released == 1 }
        assertNotNull(notification)
    }

    @Test
    fun `the screen's connection is needed until the music keeps the service alive`() {
        val intent = Intent(app, PlaybackService::class.java).setAction(PlaybackService.ACTION_BIND_SCREEN)
        val binder = service.onBind(intent) as PlaybackService.LocalBinder
        client.setRepeat(RepeatMode.ALL)
        client.addAndPlay("A.mp3")
        var atRelease: Notification? = null
        val waiting = CoroutineScope(Dispatchers.Main.immediate).launch {
            binder.awaitCommands()
            atRelease = notification
        }
        until { waiting.isCompleted }
        assertNotNull(atRelease)
    }

    @Test
    fun `commands given before the connection stands still run after the screen has gone`() {
        val late = PlaybackClient(app)
        late.connect()
        late.add("A.mp3")
        late.disconnect()
        until { released == 1 }
        until { client.state.value!!.queue.size == 1 }
    }

    @Test
    fun `a command that never finishes does not hold the service forever`() {
        val id = playlist("A.mp3")
        val opened = slowFiles()
        client.playPlaylist(id)
        client.disconnect()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FINISH_COMMANDS_MS - 1_000))
        assertEquals(0, released)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
        assertEquals(1, released)
        opened.countDown()
    }

    @Test
    fun `music pauses when Android refuses to protect the service`() {
        shadowOf(service as Service)
            .setThrowInStartForeground(ForegroundServiceStartNotAllowedException("not now"))
        client.setRepeat(RepeatMode.ALL)
        client.addAndPlay("A.mp3")
        assertTrue(client.state.value!!.playing)
        until { !client.state.value!!.playing }
        read { app.playbackWriter.flush() }
        assertEquals(client.state.value!!.currentRowId, read { app.queue.load() }.state.currentRowId)
        client.disconnect()
        until { released == 1 }
    }
}
