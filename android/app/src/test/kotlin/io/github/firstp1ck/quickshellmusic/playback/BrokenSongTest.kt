package io.github.firstp1ck.quickshellmusic.playback

import androidx.media3.common.Player
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Songs named "bad.mp3" cannot be read. */
@RunWith(RobolectricTestRunner::class)
class BrokenSongTest {
    @get:Rule
    val rig = PlayerRig()

    private val failures get() = rig.events.map { (it as PlayerEvent.SongFailed).path }

    private fun queueOf(vararg songs: String) {
        rig.songs(*songs.distinct().map { it to if ("bad" in it) null else 3 }.toTypedArray())
        songs.forEach { path -> rig.andSettle { add(path) } }
    }

    private fun assertStopped() {
        assertFalse(rig.queue.isWanted)
        assertEquals(Player.STATE_IDLE, rig.player.playbackState)
    }

    @Test
    fun `broken songs are skipped`() {
        queueOf("bad1.mp3", "bad2.mp3", "good.mp3")
        rig.andPlay { play() }
        assertEquals("good.mp3", rig.currentPath)
        assertEquals(listOf("bad1.mp3", "bad2.mp3"), failures)
    }

    @Test
    fun `playback stops when nothing can be played`() {
        queueOf("bad1.mp3", "bad2.mp3")
        rig.andSettle { setRepeat(RepeatMode.ALL) }
        rig.andSettle { setShuffle(true) }
        rig.andSettle { play() }
        rig.listenUntil { !rig.queue.isWanted }
        rig.listen(5_000)
        assertStopped()
        assertEquals(listOf("bad1.mp3", "bad2.mp3"), failures.sorted())
        rig.andSettle { play() }
        rig.listenUntil { !rig.queue.isWanted }
        assertEquals(4, failures.size)
    }

    @Test
    fun `a broken last song ends the queue`() {
        queueOf("good.mp3", "bad.mp3")
        rig.andPlay { play() }
        rig.listenUntil { !rig.queue.isWanted }
        assertStopped()
        assertEquals("good.mp3", rig.currentPath)
        assertEquals(listOf("bad.mp3"), failures)
    }

    @Test
    fun `a broken looped song stops`() {
        queueOf("bad.mp3", "good.mp3")
        rig.andSettle { setRepeat(RepeatMode.ONE) }
        rig.andSettle { play() }
        rig.listenUntil { !rig.queue.isWanted }
        rig.listen(5_000)
        assertStopped()
        assertEquals("bad.mp3", rig.currentPath)
        assertEquals(listOf("bad.mp3"), failures)
    }

    @Test
    fun `the same broken song can be queued twice`() {
        queueOf("bad.mp3", "bad.mp3", "good.mp3")
        rig.andPlay { play() }
        assertEquals("good.mp3", rig.currentPath)
        assertEquals(listOf("bad.mp3", "bad.mp3"), failures)
    }

    @Test
    fun `broken songs are tried again in the next round`() {
        queueOf("bad.mp3", "good.mp3")
        rig.andSettle { setRepeat(RepeatMode.ALL) }
        rig.andPlay { play() }
        rig.listenUntil { failures.size == 3 }
        assertTrue(rig.queue.isWanted)
        assertEquals("good.mp3", rig.currentPath)
    }

    @Test
    fun `a broken song has no play`() {
        queueOf("bad.mp3", "good.mp3")
        rig.andPlay { play() }
        assertEquals(emptyList<String>(), rig.recent())
        assertEquals(0, rig.plays("bad.mp3"))
    }
}
