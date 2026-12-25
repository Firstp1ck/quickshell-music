package io.github.firstp1ck.quickshellmusic.playback

import io.github.firstp1ck.quickshellmusic.data.PlaybackState
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.read
import io.github.firstp1ck.quickshellmusic.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayerFolderChangeTest {
    @get:Rule
    val rig = PlayerRig()

    private fun play() {
        rig.songs("A.mp3", "B.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.andSettle { add("B.mp3") }
    }

    private val collection get() = rig.stored().collection

    @Test
    fun `another collection stops the music and leaves nothing`() {
        play()
        rig.listen(11_000)
        val id = rig.playlist("A.mp3", "B.mp3")
        val other = rig.app.documents.root("other").also { rig.addFile(it, "C.mp3", 60) }
        val old = collection
        rig.choose(other, NewFolder.DIFFERENT_COLLECTION)
        rig.until { rig.queued.isEmpty() }

        assertFalse(rig.queue.isWanted)
        assertEquals(PlayerState(), rig.state)
        assertEquals(SavedQueue(old + 1, emptyList(), PlaybackState()), rig.stored())
        assertEquals(emptyList<String>(), rig.recent())
        assertTrue(read { rig.app.playlists.playlists.first().none { it.id == id } })
        rig.andPlay { addAndPlay("C.mp3") }
        rig.listen(10_100)
        assertEquals(1, rig.plays("C.mp3"))
        assertEquals(listOf("C.mp3"), rig.stored().rows.map { it.path })
    }

    @Test
    fun `everything is stopped and stored when the player reports that it stopped`() {
        play()
        rig.listen(3_000)
        var wanted: Boolean? = null
        var stored: SavedQueue? = null
        rig.inBackground {
            rig.queue.stopForFolderChange()
            stored = rig.app.queue.load()
            wanted = withContext(Dispatchers.Main) { rig.queue.isWanted }
        }
        assertEquals(false, wanted)
        assertEquals(3_000L, stored!!.state.positionMs)
    }

    @Test
    fun `an edit during a change to the same collection is not lost`() {
        play()
        // The main thread is busy, so the player learns about the choice only after the edit.
        test { rig.app.choose(rig.tree) }
        rig.queue.playNext("B.mp3")
        rig.andSettle { }
        rig.until { rig.stored().rows.size == 3 }
        assertEquals(rig.state.queue, rig.stored().rows)
    }

    @Test
    fun `the same collection in another place plays on from there`() {
        play()
        rig.listen(2_000)
        val moved = rig.app.documents.root("moved")
        rig.addFile(moved, "A.mp3", 60)
        rig.addFile(moved, "B.mp3", 60)
        val before = rig.state
        rig.choose(moved)
        rig.andSettle { saveNow() }
        assertEquals(2_000L, rig.stored().state.listenedMs)
        assertEquals(before, rig.state)
        assertTrue(rig.player.isPlaying)

        rig.app.documents.remove(rig.app.documents.nodes.getValue("doc-0"))
        rig.app.documents.opened.clear()
        rig.andPlay { next() }
        assertEquals("B.mp3", rig.currentPath)
        assertEquals(emptyList<PlayerEvent>(), rig.events)
        rig.listen(10_100)
        assertEquals(1, rig.plays("B.mp3"))
    }

    @Test
    fun `choosing the current folder again keeps saving and counting`() {
        play()
        rig.listen(2_000)
        val old = collection
        rig.choose(rig.tree)
        assertEquals(old, collection)
        rig.andSettle { saveNow() }
        assertEquals(2_000L, rig.stored().state.listenedMs)
        rig.listen(8_100)
        assertEquals(1, rig.plays("A.mp3"))
        rig.andSettle { playNext("B.mp3") }
        assertEquals(listOf("A.mp3", "B.mp3", "B.mp3"), rig.stored().rows.map { it.path })
    }

    @Test
    fun `a play right after a change to the same collection is counted`() {
        play()
        rig.listen(9_900)
        // The next song starts before the player can learn about the choice.
        test { rig.app.choose(rig.tree) }
        rig.listenWhileBusy(200)
        rig.player.seekToNextMediaItem()
        rig.andSettle { }
        rig.listen(1_000)
        assertEquals("B.mp3", rig.currentPath)
        assertEquals(1, rig.plays("A.mp3"))
        assertEquals(listOf("A.mp3"), rig.recent())
    }

    @Test
    fun `the first song of all is kept right after a change to the same collection`() {
        rig.songs("A.mp3")
        test { rig.app.choose(rig.tree) }
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(1_000)
        assertEquals(listOf("A.mp3"), rig.queued)
        assertEquals(rig.state.queue, rig.stored().rows)
    }

    @Test
    fun `what a full disk refused does not return in another collection`() {
        play()
        val other = rig.app.documents.root("other").also { rig.addFile(it, "C.mp3", 60) }
        rig.withFullDisk("queue_entries") {
            rig.andSettle { add("A.mp3") }
            rig.restart { rig.choose(other, NewFolder.DIFFERENT_COLLECTION) }
        }
        assertEquals(PlayerState(), rig.state)
        rig.andSettle { add("C.mp3") }
        assertEquals(listOf("C.mp3"), rig.stored().rows.map { it.path })
    }

    @Test
    fun `an ended service is not used again but its last save is waited for`() {
        play()
        rig.listen(3_000)
        rig.restart {
            val ended = rig.queue
            // Shows any use of the released player.
            rig.player.playWhenReady = true
            var stored: SavedQueue? = null
            rig.inBackground {
                ended.stopForFolderChange()
                stored = rig.app.queue.load()
            }
            assertTrue(rig.player.playWhenReady)
            assertEquals(3_000L, stored!!.state.positionMs)
        }
        assertEquals(3_000L, rig.queue.positionMs)
    }
}
