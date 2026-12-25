package io.github.firstp1ck.quickshellmusic.playback

import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlaylistStartTest {
    @get:Rule
    val rig = PlayerRig()

    @Test
    fun `a playlist starts at the tapped entry without the missing songs`() {
        rig.songs("A.mp3", "B.mp3", "old.mp3")
        rig.andPlay { addAndPlay("old.mp3") }
        rig.andSettle { setShuffle(true) }
        rig.andSettle { setRepeat(RepeatMode.ONE) }
        val id = rig.playlist("missing.mp3", "A.mp3", "missing.mp3", "B.mp3", "A.mp3")
        rig.andSettle { playPlaylist(id, 4) }
        rig.until { rig.queued.size == 3 }
        rig.andPlay { play() }

        assertEquals(listOf("A.mp3", "B.mp3", "A.mp3"), rig.queued)
        assertEquals(rig.state.queue[2], rig.state.current)
        assertEquals(false to RepeatMode.OFF, rig.state.shuffle to rig.state.repeat)
        assertEquals(listOf<PlayerEvent>(PlayerEvent.SongsSkipped(2)), rig.events)
        assertEquals(rig.state.queue, rig.stored().rows)
        assertEquals(rig.state.currentRowId, rig.stored().state.currentRowId)
    }

    @Test
    fun `the last of two equal entries starts`() {
        rig.songs("A.mp3", "B.mp3")
        val id = rig.playlist("missing.mp3", "A.mp3", "B.mp3", "A.mp3")
        rig.queue.playPlaylist(id, 3)
        rig.until { rig.queue.current != null }
        rig.andSettle { }
        assertEquals(listOf("A.mp3", "B.mp3", "A.mp3"), rig.queued)
        assertEquals(rig.state.queue[2], rig.state.current)
        assertTrue(rig.queue.isWanted)
    }

    @Test
    fun `a tap on a list that was edited meanwhile starts no other song`() {
        rig.songs("A.mp3", "B.mp3", "C.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        val id = rig.playlist("A.mp3", "B.mp3", "C.mp3")
        rig.inBackground { rig.app.playlists.remove(id, 0, "A.mp3", listOf("A.mp3", "B.mp3", "C.mp3")) }
        rig.queue.playPlaylist(id, 1, "B.mp3")
        rig.inBackground { rig.queue.awaitCommands() }
        assertEquals(listOf("A.mp3"), rig.queued)
        rig.queue.playPlaylist(id, 0, "B.mp3")
        rig.until { rig.queued.size == 2 }
        rig.andSettle { }
        assertEquals(listOf("B.mp3", "C.mp3"), rig.upcoming)
    }

    @Test
    fun `a missing entry starts with the next one that exists`() {
        rig.songs("A.mp3", "B.mp3")
        val id = rig.playlist("A.mp3", "missing.mp3", "B.mp3", "missing.mp3")
        for ((position, expected) in listOf(1 to "B.mp3", 3 to "B.mp3", 0 to "A.mp3")) {
            val before = rig.state.currentRowId
            rig.queue.playPlaylist(id, position)
            rig.until { rig.state.currentRowId != before }
            rig.andSettle { }
            assertEquals(expected, rig.currentPath)
        }
    }

    @Test
    fun `a shuffled start plays every song from a random first one`() {
        val songs = (0..9).map { "$it.mp3" }
        rig.songs(*songs.toTypedArray())
        rig.andSettle { setRepeat(RepeatMode.ALL) }
        val id = rig.playlist(*songs.toTypedArray())
        val firsts = (1..6).map {
            val before = rig.state.currentRowId
            rig.queue.shufflePlaylist(id)
            rig.until { rig.state.currentRowId != before }
            rig.andSettle { }
            assertEquals(songs, rig.upcoming.sorted())
            assertEquals(songs, rig.queued)
            assertTrue(rig.state.shuffle)
            assertEquals(RepeatMode.ALL, rig.state.repeat)
            rig.currentPath
        }
        assertTrue(firsts.toSet().size > 1)
        assertEquals(emptyList<PlayerEvent>(), rig.events)
    }

    @Test
    fun `nothing changes when every song is missing`() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.andSettle { setRepeat(RepeatMode.ONE) }
        rig.andSettle { setShuffle(true) }
        rig.listen(2_000)
        val before = rig.state
        val stored = rig.stored()
        val id = rig.playlist("missing.mp3", "gone.mp3")
        rig.queue.playPlaylist(id, 1)
        rig.queue.shufflePlaylist(id)
        rig.queue.playPlaylist(id + 1, 0)
        rig.until { rig.events.size == 3 }
        rig.andSettle { }
        assertEquals(List(3) { PlayerEvent.NothingToPlay }, rig.events)
        assertEquals(before, rig.state)
        assertEquals(stored, rig.stored())
        assertTrue(rig.player.isPlaying)
        assertFalse(rig.queue.positionMs < 2_000)
    }

    private fun lose(vararg songs: String) =
        songs.forEach { rig.app.documents.nodes.remove(rig.app.documents.find(it).id) }

    @Test
    fun `the queue stays when no file of the playlist can be opened`() {
        rig.songs("A.mp3", "B.mp3", "C.mp3")
        rig.andPlay { addAndPlay("C.mp3") }
        rig.andSettle { setRepeat(RepeatMode.ONE) }
        rig.listen(2_000)
        val before = rig.state
        val stored = rig.stored()
        val id = rig.playlist("C.mp3", "A.mp3", "B.mp3")
        lose("A.mp3", "B.mp3")
        // C can be opened, but it would not play after A.
        rig.queue.playPlaylist(id, 1)
        rig.until { rig.events.size == 1 }
        lose("C.mp3")
        rig.queue.playPlaylist(id, 0)
        rig.queue.shufflePlaylist(id)
        rig.until { rig.events.size == 3 }
        rig.andSettle { }
        assertEquals(List(3) { PlayerEvent.NothingToPlay }, rig.events)
        assertEquals(before, rig.state)
        assertEquals(stored, rig.stored())
        assertTrue(rig.player.isPlaying)
    }

    @Test
    fun `a playlist whose first file is gone starts with the next one`() {
        rig.songs("A.mp3", "B.mp3")
        val id = rig.playlist("A.mp3", "B.mp3")
        lose("A.mp3")
        rig.queue.playPlaylist(id, 0)
        rig.until { rig.queue.current != null }
        rig.andPlay { }
        assertEquals("B.mp3", rig.currentPath)
        assertEquals(listOf("A.mp3", "B.mp3"), rig.queued)
        assertEquals(listOf<PlayerEvent>(PlayerEvent.SongFailed("A.mp3")), rig.events)
    }

    @Test
    fun `with repeat, a playlist also starts when only an earlier file can be opened`() {
        rig.songs("A.mp3", "B.mp3")
        rig.andSettle { setRepeat(RepeatMode.ALL) }
        val id = rig.playlist("A.mp3", "B.mp3")
        lose("B.mp3")
        rig.queue.playPlaylist(id, 1)
        rig.until { rig.queue.current != null }
        rig.andPlay { }
        assertEquals("A.mp3", rig.currentPath)
    }
}
