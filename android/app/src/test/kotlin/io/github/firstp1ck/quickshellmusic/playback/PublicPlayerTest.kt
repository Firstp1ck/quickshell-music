package io.github.firstp1ck.quickshellmusic.playback

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Bundle
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import io.github.firstp1ck.quickshellmusic.TestApp
import io.github.firstp1ck.quickshellmusic.awaitOrFail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CountDownLatch
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import android.media.MediaMetadata as SystemMetadata

/** What another app and the system see and can do. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [RecordedMediaSession::class])
class PublicPlayerTest {
    @get:Rule
    val rig = PlayerRig()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val session by lazy {
        val player = PublicPlayer(rig.player, rig.queue, rig.app.library, scope, "Private track")
        MediaSession.Builder(rig.app.context, player).setCallback(PublicAccess).build()
    }
    private val other by lazy { connect() }
    private val seen = Seen()
    private val private = MediaMetadata.Builder().setTitle("Private track").build()

    @Before
    fun forget() = RecordedMediaSession.forget()

    @After
    fun disconnect() {
        try {
            other.release()
        } finally {
            session.release()
            scope.cancel()
        }
    }

    private fun connect(): MediaController {
        val packages = shadowOf(rig.app.context.packageManager)
        packages.installPackage(
            PackageInfo().apply {
                packageName = OTHER_APP
                applicationInfo = ApplicationInfo().apply {
                    packageName = OTHER_APP
                    uid = OTHER_UID
                }
            },
        )
        packages.setPackagesForUid(OTHER_UID, OTHER_APP)
        ShadowBinder.setCallingUid(OTHER_UID)
        val otherApp = object : ContextWrapper(rig.app.context) {
            override fun getApplicationContext(): Context = this
            override fun getPackageName() = OTHER_APP
        }
        val controller = MediaController.Builder(otherApp, session.token)
            .setApplicationLooper(Looper.getMainLooper()).setListener(seen).buildAsync()
        untilOnMain { controller.isDone && session.connectedControllers.isNotEmpty() }
        ShadowBinder.reset()
        assertEquals(OTHER_APP to OTHER_UID, session.connectedControllers.single().let { it.packageName to it.uid })
        return controller.get().also { it.addListener(seen) }
    }

    /** Files whose own tags and cover differ from the library. The library knows a title and an artist. */
    private fun taggedSongs(vararg paths: String) {
        rig.songs(*paths)
        for (path in paths) {
            val file = rig.app.documents.find(path.substringAfterLast('/'))
            // The library's tags are looked up by content, so every file needs its own.
            val content = checkNotNull(javaClass.getResource("/tagged.mp3")).readBytes() + file.id.toByteArray()
            file.content = content
            file.size = content.size.toLong()
            rig.app.tag(file, TestApp.TITLE to "Title of $path", TestApp.ARTIST to "Artist of $path")
        }
        rig.inBackground { rig.app.scan() }
    }

    private fun assertFileTagsParsed() {
        assertEquals("Embedded title", rig.player.mediaMetadata.title.toString())
        assertNotNull(rig.player.mediaMetadata.artworkData)
    }

    @Test
    fun `a private song shows neither name, tags nor cover in any channel`() {
        taggedSongs(".NSFW/secret.mp3")
        rig.andSettle { add(".NSFW/secret.mp3") }
        other
        rig.until { seen.metadata.isNotEmpty() || other.mediaMetadata == private }
        assertNull(rig.player.mediaMetadata.title)
        assertEquals(private, other.mediaMetadata)

        rig.andPlay { play() }
        assertFileTagsParsed()
        rig.until { other.isPlaying }
        rig.andSettle { pause() }
        rig.until { !other.isPlaying }

        assertEquals(private, other.mediaMetadata)
        assertEquals(private, other.currentMediaItem!!.mediaMetadata)
        assertEquals(rig.row(".NSFW/secret.mp3").toString(), other.currentMediaItem!!.mediaId)
        assertNull(other.currentMediaItem!!.localConfiguration)
        assertEquals(setOf(private), seen.metadata.toSet() + private)
        assertEquals(emptyList<Tracks.Group>(), seen.tracks.flatMap { it.groups })

        val shown = RecordedMediaSession.metadata.filterNotNull()
        assertTrue(shown.isNotEmpty())
        for (metadata in shown) {
            val texts = metadata.keySet().filter { it !in NUMBERS }.associateWith { metadata.getText(it)?.toString() }
            assertEquals(setOf("Private track", rig.row(".NSFW/secret.mp3").toString()), texts.values.toSet())
            assertNull(metadata.description.iconBitmap)
        }
        assertTrue(RecordedMediaSession.queues.all { it.isNullOrEmpty() })
    }

    @Test
    fun `an ordinary song shows the library's text and no cover`() {
        taggedSongs("A.mp3")
        val expected = MediaMetadata.Builder().setTitle("Title of A.mp3").setArtist("Artist of A.mp3").build()
        rig.andSettle { add("A.mp3") }
        rig.until { other.mediaMetadata == expected }
        rig.andPlay { play() }
        assertFileTagsParsed()
        rig.until { other.isPlaying }
        assertEquals(expected, other.mediaMetadata)
        assertTrue(seen.metadata.all { it.artworkData == null && it.artworkUri == null })
    }

    @Test
    fun `a private song after an ordinary one shows nothing of either`() {
        taggedSongs("A.mp3", ".NSFW/secret.mp3")
        rig.andSettle { add("A.mp3") }
        rig.andSettle { add(".NSFW/secret.mp3") }
        rig.andPlay { play() }
        other
        rig.until { other.mediaMetadata.title == "Title of A.mp3" }
        RecordedMediaSession.metadata.clear()
        seen.metadata.clear()
        rig.andPlay { next() }
        rig.until { other.mediaMetadata == private }
        assertEquals(setOf(private), seen.metadata.toSet())
        rig.until { RecordedMediaSession.metadata.isNotEmpty() }
        assertEquals(
            setOf("Private track"),
            RecordedMediaSession.metadata.map { it!!.getString(SystemMetadata.METADATA_KEY_TITLE) }.toSet(),
        )
    }

    @Test
    fun `the queue stays inside the app`() {
        rig.songs("A.mp3", "B.mp3", "C.mp3", "D.mp3", "E.mp3")
        listOf("A.mp3", "B.mp3", "C.mp3", "D.mp3", "E.mp3").forEach { path -> rig.andSettle { add(path) } }
        rig.andPlay { next() }
        other
        rig.andPlay { next() }
        rig.until { other.currentMediaItem?.mediaId == rig.row("C.mp3").toString() }
        assertEquals(1, other.mediaItemCount)
        val window = Timeline.Window()
        for (timeline in seen.timelines) {
            assertTrue(timeline.windowCount <= 1)
            if (!timeline.isEmpty) assertNull(timeline.getWindow(0, window).mediaItem.localConfiguration)
        }
        assertTrue(RecordedMediaSession.queues.all { it.isNullOrEmpty() })
        assertEquals("C", other.mediaMetadata.title)
    }

    @Test
    fun `another app has only the five commands and what is needed to show the song`() {
        rig.songs("A.mp3", "B.mp3")
        rig.andSettle { add("A.mp3") }
        rig.andSettle { add("B.mp3") }
        val allowed = setOf(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA,
        )
        assertEquals(allowed, (0 until other.availableCommands.size()).map(other.availableCommands::get).toSet() - Player.COMMAND_RELEASE)
        assertEquals(emptySet<SessionCommand>(), other.availableSessionCommands.commands)

        val before = rig.state
        other.setMediaItem(MediaItem.fromUri("content://other/song"))
        other.addMediaItem(MediaItem.fromUri("content://other/song"))
        other.removeMediaItem(0)
        other.clearMediaItems()
        other.repeatMode = Player.REPEAT_MODE_ALL
        other.shuffleModeEnabled = true
        other.seekToDefaultPosition(1)
        other.stop()
        val custom = other.sendCustomCommand(SessionCommand("anything", Bundle.EMPTY), Bundle.EMPTY)
        rig.until { custom.isDone }
        assertEquals(SessionResult.RESULT_ERROR_PERMISSION_DENIED, custom.get().resultCode)
        rig.settle()
        assertEquals(before, rig.state)

        rig.andPlay { other.play() }
        assertTrue(rig.state.playing)
        rig.andPlay { other.seekTo(30_000) }
        rig.until { rig.queue.positionMs >= 30_000 }
        rig.andPlay { other.seekToNext() }
        rig.until { rig.currentPath == "B.mp3" }
        rig.andPlay { other.seekToPrevious() }
        rig.until { rig.currentPath == "A.mp3" }
        rig.andSettle { other.pause() }
        rig.until { !rig.queue.isWanted }
    }

    @Test
    fun `a seek of another app that waited does not move the song that came meanwhile`() {
        rig.songs("A.mp3", "B.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.until { other.isPlaying }
        val id = rig.playlist("B.mp3")
        val opened = CountDownLatch(1)
        rig.app.documents.onOpen = { if (it.name == "B.mp3") opened.awaitOrFail() }
        rig.queue.playPlaylist(id)
        rig.until { rig.app.documents.opened.last() == "B.mp3" }
        other.seekTo(30_000)
        repeat(20) { shadowOf(Looper.getMainLooper()).idle() }
        opened.countDown()
        rig.until { rig.currentPath == "B.mp3" }
        rig.andPlay { }
        assertTrue(rig.queue.positionMs < 30_000)
    }

    @Test
    fun `an error tells other apps nothing about the song`() {
        rig.songs("secret.mp3" to null)
        rig.andSettle { add("secret.mp3") }
        other
        rig.andSettle { play() }
        rig.listenUntil { rig.events.isNotEmpty() }
        rig.until { !other.playWhenReady }
        assertEquals(listOf<PlayerEvent>(PlayerEvent.SongFailed("secret.mp3")), rig.events)
        assertEquals(emptyList<PlaybackException>(), seen.errors)
        assertNull(other.playerError)
        assertTrue(RecordedMediaSession.states.all { it?.errorMessage == null })
    }

    private class Seen : MediaController.Listener, Player.Listener {
        val metadata = mutableListOf<MediaMetadata>()
        val timelines = mutableListOf<Timeline>()
        val tracks = mutableListOf<Tracks>()
        val errors = mutableListOf<PlaybackException>()

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            metadata += mediaMetadata
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mediaItem?.let { metadata += it.mediaMetadata }
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            timelines += timeline
            val window = Timeline.Window()
            for (index in 0 until timeline.windowCount) metadata += timeline.getWindow(index, window).mediaItem.mediaMetadata
        }

        override fun onTracksChanged(tracks: Tracks) {
            this.tracks += tracks
        }

        override fun onPlayerErrorChanged(error: PlaybackException?) {
            error?.let { errors += it }
        }
    }

    private companion object {
        const val OTHER_APP = "com.example.other"
        const val OTHER_UID = 12_345
        val NUMBERS = setOf(SystemMetadata.METADATA_KEY_DURATION, "android.media.metadata.ADVERTISEMENT")
    }
}
