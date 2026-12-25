package io.github.firstp1ck.quickshellmusic.playback

import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QueuePlayerTest {
    @get:Rule
    val rig = PlayerRig()

    private fun queueOf(vararg paths: String) {
        rig.songs(*paths)
        paths.forEach { path -> rig.andSettle { add(path) } }
    }

    @Test
    fun `an added song waits, a tapped one plays`() {
        queueOf("A.mp3", "B.mp3")
        assertEquals("A.mp3", rig.currentPath)
        assertFalse(rig.state.playing)
        rig.andPlay { addAndPlay("A.mp3") }
        assertEquals(listOf("A.mp3", "B.mp3", "A.mp3"), rig.queued)
        assertEquals(rig.state.queue.last(), rig.state.current)
        assertTrue(rig.state.playing)
        assertEquals(60_000L, rig.state.durationMs)
    }

    @Test
    fun `next and previous stop at the end and restart at the beginning`() {
        queueOf("A.mp3", "B.mp3")
        rig.andPlay { next() }
        assertEquals("B.mp3", rig.currentPath)
        rig.listen(5_000)
        rig.andPlay { previous() }
        assertEquals("A.mp3", rig.currentPath)
        rig.listen(5_000)
        rig.andPlay { previous() }
        assertEquals("A.mp3", rig.currentPath)
        assertTrue(rig.queue.positionMs < 100)

        rig.andPlay { next() }
        rig.andSettle { next() }
        assertEquals("A.mp3", rig.currentPath)
        assertFalse(rig.state.playing)
        rig.andPlay { play() }
        assertEquals("A.mp3", rig.currentPath)
    }

    @Test
    fun `both repeat modes wrap, and next leaves a looped song`() {
        for (mode in listOf(RepeatMode.ALL, RepeatMode.ONE)) {
            if (mode == RepeatMode.ALL) queueOf("A.mp3", "B.mp3", "C.mp3")
            rig.andSettle { setRepeat(mode) }
            rig.andPlay { previous() }
            assertEquals("C.mp3", rig.currentPath)
            rig.andPlay { next() }
            assertEquals("A.mp3", rig.currentPath)
        }
    }

    @Test
    fun `the end of the queue returns to its first song`() {
        rig.songs("A.mp3" to 3, "B.mp3" to 3)
        rig.andPlay { addAndPlay("A.mp3") }
        rig.andSettle { add("B.mp3") }
        rig.listenUntil { rig.currentPath == "B.mp3" }
        assertTrue(rig.state.playing)
        rig.listenUntil { !rig.state.playing }
        assertEquals("A.mp3", rig.currentPath)
        assertEquals(0, rig.queue.positionMs)
        assertEquals(rig.row("A.mp3"), rig.stored().state.currentRowId)
    }

    @Test
    fun `play next requests keep their order with shuffle, also after a restart`() {
        val songs = (0..9).map { "$it.mp3" }.toTypedArray()
        rig.songs(*songs, "A.mp3", "B.mp3", "C.mp3")
        songs.forEach { path -> rig.andSettle { add(path) } }
        rig.andPlay { jumpTo(rig.row("3.mp3")) }
        rig.andSettle { setShuffle(true) }
        val unrelated = rig.upcoming.first { it != "3.mp3" && it != "7.mp3" }
        rig.andSettle { playNext("A.mp3") }
        rig.andSettle { moveNext(rig.row("7.mp3")) }
        rig.andSettle { playNext("B.mp3") }
        rig.andSettle { remove(rig.row(unrelated)) }
        rig.andSettle { add("C.mp3") }

        val expected = rig.upcoming
        assertEquals(listOf("3.mp3", "B.mp3", "7.mp3", "A.mp3"), expected.take(4))
        assertEquals("C.mp3", expected.last())
        assertEquals(12, expected.toSet().size)
        rig.restart()
        assertEquals(expected, rig.upcoming)
        rig.crash()
        assertEquals(expected, rig.upcoming)
        for (path in expected.drop(1)) {
            rig.andPlay { next() }
            assertEquals(path, rig.currentPath)
        }
    }

    @Test
    fun `shuffle plays every song once and starts a new round with repeat`() {
        val songs = (0..5).map { "$it.mp3" }
        rig.songs(*songs.toTypedArray())
        songs.forEach { path -> rig.andSettle { add(path) } }
        rig.andSettle { setRepeat(RepeatMode.ALL) }
        rig.andSettle { setShuffle(true) }
        val played = listOf("0.mp3") + List(15) {
            rig.andPlay { next() }
            rig.currentPath!!
        }
        // The last song of a round is the first one of the next round.
        val rounds = played.windowed(songs.size, step = songs.size - 1)
        assertEquals(3, rounds.size)
        rounds.forEach { assertEquals(songs, it.sorted()) }
        val cycles = rounds.map { round -> round.indexOf("0.mp3").let { round.drop(it) + round.take(it) } }
        assertTrue(cycles.toSet().size > 1)
        rig.andSettle { setShuffle(false) }
        assertEquals(songs, rig.queued)
    }

    @Test
    fun `a jump with shuffle skips no waiting song`() {
        queueOf("A.mp3", "B.mp3", "C.mp3", "D.mp3")
        rig.andSettle { setShuffle(true) }
        val (first, second, third, last) = rig.upcoming
        rig.andPlay { jumpTo(rig.row(third)) }
        assertEquals(listOf(third, second, last), rig.upcoming)
        rig.andPlay { previous() }
        assertEquals(first, rig.currentPath)
    }

    @Test
    fun `the current row cannot move behind itself`() {
        queueOf("A.mp3", "B.mp3", "C.mp3")
        rig.andPlay { next() }
        val before = rig.state
        rig.andSettle { moveNext(rig.row("B.mp3")) }
        assertEquals(before, rig.state)
        rig.andSettle { moveNext(rig.row("A.mp3")) }
        assertEquals(listOf("B.mp3", "A.mp3", "C.mp3"), rig.queued)
    }

    @Test
    fun `removing the current song continues with the next one`() {
        queueOf("A.mp3", "B.mp3", "C.mp3")
        rig.andPlay { jumpTo(rig.row("B.mp3")) }
        rig.andPlay { remove(rig.row("B.mp3")) }
        assertEquals("C.mp3", rig.currentPath)
        rig.andSettle { remove(rig.row("C.mp3")) }
        assertEquals("A.mp3", rig.currentPath)
        assertFalse(rig.state.playing)
        rig.andSettle { remove(rig.row("A.mp3")) }
        assertEquals(PlayerState(), rig.state.copy(durationMs = null))
        assertEquals(emptyList<QueueRow>(), rig.stored().rows)
        assertNull(rig.stored().state.currentRowId)

        rig.andPlay { addAndPlay("B.mp3") }
        rig.listen(10_100)
        assertEquals(1, rig.plays("B.mp3"))
    }

    @Test
    fun `a removed row's number is not used again`() {
        queueOf("A.mp3", "B.mp3")
        val removed = rig.row("B.mp3")
        rig.andSettle { remove(removed) }
        rig.andSettle { add("B.mp3") }
        assertTrue(rig.row("B.mp3") > removed)
    }

    @Test
    fun `every edit is stored at once`() {
        queueOf("A.mp3", "B.mp3", "C.mp3")
        fun assertStored() {
            assertEquals(rig.state.queue, rig.stored().rows)
            assertEquals(rig.state.currentRowId, rig.stored().state.currentRowId)
            assertEquals(rig.state.shuffle to rig.state.repeat, rig.stored().state.let { it.shuffle to it.repeat })
        }
        assertStored()
        val edits = listOf<QueuePlayer.() -> Unit>(
            { playNext("C.mp3") }, { moveNext(rig.row("B.mp3")) }, { setShuffle(true) }, { setRepeat(RepeatMode.ONE) },
            { remove(rig.row("B.mp3")) }, { addAndPlay("A.mp3") }, { next() },
        )
        for (edit in edits) {
            val before = rig.state
            rig.andSettle(edit)
            assertTrue(before != rig.state)
            assertStored()
        }
        rig.andPlay { seekTo(20_000) }
        assertEquals(20_000L, rig.stored().state.positionMs)
        rig.listen(3_000)
        rig.andSettle { pause() }
        assertEquals(23_000L, rig.stored().state.positionMs)
    }

    @Test
    fun `a restart restores everything, paused and without opening a file`() {
        queueOf("A.mp3", "B.mp3", "B.mp3")
        rig.andSettle { setShuffle(true) }
        rig.andSettle { setRepeat(RepeatMode.ALL) }
        rig.andPlay { jumpTo(rig.state.queue.last().id) }
        rig.listen(4_000)
        val before = rig.state
        rig.app.documents.opened.clear()
        rig.restart()
        rig.listen(5_000)
        assertEquals(before.copy(playing = false, durationMs = null), rig.state)
        assertEquals(4_000, rig.queue.positionMs / 100 * 100)
        assertEquals(emptyList<String>(), rig.app.documents.opened)
        assertFalse(rig.queue.isWanted)

        rig.andPlay { play() }
        assertTrue(rig.queue.positionMs >= 4_000)
    }

    @Test
    fun `a deleted current song is restored paused and then skipped`() {
        queueOf("A.mp3", "B.mp3")
        rig.andPlay { play() }
        rig.app.documents.remove(rig.app.documents.find("A.mp3"))
        rig.inBackground { rig.app.scan() }
        rig.restart()
        assertEquals("A.mp3", rig.currentPath)
        assertFalse(rig.state.playing)
        rig.andPlay { play() }
        assertEquals("B.mp3", rig.currentPath)
        assertEquals(listOf<PlayerEvent>(PlayerEvent.SongFailed("A.mp3")), rig.events)
    }

    @Test
    fun `file names with special characters play`() {
        queueOf("50% #1?/a:b & c.mp3")
        rig.andPlay { play() }
        assertEquals(emptyList<PlayerEvent>(), rig.events)
    }
}
