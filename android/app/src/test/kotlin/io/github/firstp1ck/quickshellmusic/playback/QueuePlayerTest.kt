package io.github.firstp1ck.quickshellmusic.playback

import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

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

    /** Plays on to the last song of the current pass. */
    private fun toEndOfPass() {
        fun atEnd() = rig.state.current == PlayQueue(rig.state.queue).order(true).last()
        repeat(rig.queued.size) { if (!atEnd()) rig.andPlay { next() } }
        assertTrue(atEnd())
    }

    private fun shuffledQueue(size: Int): List<String> {
        val songs = (0 until size).map { "$it.mp3" }
        queueOf(*songs.toTypedArray())
        rig.andSettle { setRepeat(RepeatMode.ALL) }
        rig.andSettle { setShuffle(true) }
        return songs
    }

    @Test
    fun `every pass of a repeated shuffle plays each song once in a new order`() {
        val songs = shuffledQueue(5)
        for (seed in 1..4) {
            rig.random = Random(seed)
            rig.restart()
            // Starts a pass with the current song, whatever the one before did.
            rig.andSettle { setShuffle(false) }
            rig.andSettle { setShuffle(true) }
            val played = mutableListOf(rig.currentPath!!)
            repeat(songs.size * 6 - 1) {
                val announced = rig.upcoming[1]
                rig.andPlay { next() }
                assertEquals("The next song is known early", announced, rig.currentPath)
                played += rig.currentPath!!
            }
            val passes = played.chunked(songs.size)
            passes.forEach { assertEquals("Seed $seed: $played", songs, it.sorted()) }
            for ((old, new) in passes.zipWithNext()) assertNotEquals("Seed $seed: $played", old.last(), new.first())
            assertTrue(passes.toSet().size > 1)
            // The song that ended a pass is not bound to one place in the next.
            assertTrue(passes.zipWithNext { old, new -> new.indexOf(old.last()) }.toSet().size > 1)
        }
        rig.andSettle { setShuffle(false) }
        assertEquals(songs, rig.queued)
    }

    @Test
    fun `two songs take turns in a repeated shuffle`() {
        shuffledQueue(2)
        val played = List(6) { rig.andPlay { next() }.let { rig.currentPath } }
        for ((old, new) in played.zipWithNext()) assertNotEquals(old, new)
    }

    @Test
    fun `a repeated shuffle passes to the next round by itself`() {
        rig.songs("0.mp3" to 3, "1.mp3" to 3, "2.mp3" to 3)
        listOf("0.mp3", "1.mp3", "2.mp3").forEach { path -> rig.andSettle { add(path) } }
        rig.andSettle { setRepeat(RepeatMode.ALL) }
        rig.andSettle { setShuffle(true) }
        rig.andPlay { play() }
        val played = mutableListOf(rig.currentPath!!)
        repeat(8) {
            rig.listenUntil { rig.currentPath != played.last() }
            played += rig.currentPath!!
        }
        played.chunked(3).forEach { assertEquals(listOf("0.mp3", "1.mp3", "2.mp3"), it.sorted()) }
    }

    @Test
    fun `play next during the last song of a pass still plays next`() {
        val songs = shuffledQueue(5)
        rig.addFile(rig.tree, "new.mp3", 60)
        rig.inBackground { rig.app.scan() }
        toEndOfPass()
        val last = rig.currentPath!!
        rig.andSettle { playNext("new.mp3") }
        assertEquals(listOf(last, "new.mp3"), rig.upcoming.take(2))
        rig.andPlay { next() }
        assertEquals("new.mp3", rig.currentPath)
        val next = List(6) { rig.andPlay { next() }.let { rig.currentPath!! } }
        assertEquals((songs + "new.mp3").sorted(), next.sorted())
        assertNotEquals("new.mp3", next.first())
    }

    @Test
    fun `an edit during the last song of a pass keeps the next pass complete`() {
        val songs = shuffledQueue(5)
        /** Makes the edit, given the announced pass, and expects the pass in the returned order. */
        fun check(name: String, edit: (List<String>) -> List<String>) {
            toEndOfPass()
            val last = rig.currentPath!!
            val pass = rig.upcomingPass
            val expected = edit(pass)
            if (rig.currentPath == last) rig.andPlay { next() }
            val played = listOf(rig.currentPath!!) + List(4) { rig.andPlay { next() }.let { rig.currentPath!! } }
            assertEquals("$name: $played", songs, played.sorted())
            // The song that ended the pass before may come anywhere after the first.
            assertEquals("$name: $played", expected, played - last)
            assertNotEquals(name, last, played.first())
        }
        check("next one again") { rig.andSettle { moveNext(rig.row(it[0])) }; it }
        check("another one") { rig.andSettle { moveNext(rig.row(it[2])) }; listOf(it[2]) + (it - it[2]) }
        check("jump to the next one") { rig.andPlay { jumpTo(rig.row(it[0])) }; it }
        check("jump to another one") { rig.andPlay { jumpTo(rig.row(it[2])) }; listOf(it[2]) + (it - it[2]) }
        check("repeat again") { rig.andSettle { setRepeat(RepeatMode.ALL) }; it }

        toEndOfPass()
        val pass = rig.upcomingPass
        rig.andSettle { remove(rig.row(pass[1])) }
        assertEquals(pass - pass[1], rig.upcomingPass)
        rig.andPlay { next() }
        assertEquals(pass[0], rig.currentPath)
    }

    /** What plays after the last song of a pass. */
    private val PlayerRig.upcomingPass get() = upcoming.drop(1)

    @Test
    fun `previous returns to the song before, also around the start of a pass`() {
        val songs = shuffledQueue(5)
        for (seed in 1..4) {
            rig.random = Random(seed)
            rig.restart()
            val played = mutableListOf<String>()
            fun playOn() {
                rig.andPlay { next() }
                played += rig.currentPath!!
            }
            toEndOfPass()
            repeat(5) { playOn() }
            val (before, last) = played.takeLast(2)
            rig.andPlay { previous() }
            assertEquals("Before the last song", before, rig.currentPath)
            rig.andPlay { next() }
            assertEquals(last, rig.currentPath)

            rig.andPlay { next() }
            val first = rig.currentPath
            rig.andPlay { previous() }
            assertEquals("Before the first song", last, rig.currentPath)
            val pass = rig.upcoming
            assertEquals(songs, pass.sorted())
            assertEquals(listOf(last, first), pass.take(2))
            for (path in pass.drop(1)) {
                rig.andPlay { next() }
                assertEquals(path, rig.currentPath)
            }
        }
    }

    @Test
    fun `previous goes back through the pass before, also after a restart`() {
        shuffledQueue(5)
        toEndOfPass()
        rig.andPlay { next() }
        val played = mutableListOf(rig.currentPath!!)
        fun playOn(count: Int) = repeat(count) {
            rig.andPlay { next() }
            played += rig.currentPath!!
        }
        fun goBack(name: String, count: Int, interrupt: () -> Unit = {}) {
            val way = played.takeLast(count + 1)
            val before = way.dropLast(1).reversed()
            val back = before.map {
                interrupt()
                rig.andPlay { previous() }
                rig.currentPath
            }
            assertEquals("$name: $played", before, back)
            // Forward again it is the same way, until a song would play twice in one pass.
            val once = way.withIndex().takeWhile { (index, path) -> path !in way.take(index) }.map { it.value }
            val forward = List(once.size - 1) { rig.andPlay { next() }.let { rig.currentPath } }
            assertEquals("$name: $played", once.drop(1), forward)
            repeat(way.size - once.size) { played.removeAt(played.lastIndex) }
        }
        playOn(4)
        goBack("last song", 4)
        goBack("last song, stopped", 4) { rig.restart() }
        goBack("last song, ended", 4) { rig.crash() }
        playOn(1)
        goBack("first song", 5) { rig.crash() }
        playOn(2)
        goBack("second song", 5)

        val gone = played[played.size - 3]
        rig.andSettle { remove(rig.row(gone)) }
        rig.andPlay { previous() }
        assertEquals(played[played.size - 2], rig.currentPath)
        rig.andPlay { previous() }
        assertEquals("Skips the removed song", played[played.size - 4], rig.currentPath)
    }

    @Test
    fun `an edit of the first song of a pass keeps the way back`() {
        shuffledQueue(5)
        var last: String
        var first: String
        var second: String
        do {
            toEndOfPass()
            last = rig.currentPath!!
            rig.andPlay { next() }
            first = rig.currentPath!!
            rig.andPlay { next() }
            second = rig.currentPath!!
        } while (second == last)
        rig.andSettle { moveNext(rig.row(first)) }
        rig.andPlay { next() }
        assertEquals(first, rig.currentPath)
        rig.andPlay { previous() }
        assertEquals(second, rig.currentPath)
        rig.andPlay { previous() }
        assertEquals(last, rig.currentPath)
    }

    @Test
    fun `an added song does not overtake play next during the last song of a pass`() {
        shuffledQueue(5)
        rig.addFile(rig.tree, "new.mp3", 60)
        rig.inBackground { rig.app.scan() }
        toEndOfPass()
        val wanted = rig.upcomingPass[2]
        rig.andSettle { moveNext(rig.row(wanted)) }
        val pass = rig.upcomingPass
        rig.andSettle { add("new.mp3") }
        assertEquals(pass + "new.mp3", rig.upcomingPass)
        rig.andPlay { next() }
        assertEquals(wanted, rig.currentPath)
    }

    @Test
    fun `a restart around the start of a pass keeps the pass complete`() {
        val songs = shuffledQueue(5)
        for (restart in listOf<() -> Unit>({ rig.restart() }, { rig.crash() })) {
            toEndOfPass()
            val last = rig.currentPath
            val announced = rig.upcoming
            restart()
            assertEquals(announced, rig.upcoming)

            rig.andPlay { next() }
            assertEquals(announced[1], rig.currentPath)
            val pass = rig.upcoming
            assertEquals(songs, pass.sorted())
            assertNotEquals(last, pass.first())
            restart()
            assertEquals(pass, rig.upcoming)
            val played = listOf(rig.currentPath!!) + List(4) { rig.andPlay { next() }.let { rig.currentPath!! } }
            assertEquals(pass, played)
        }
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
    fun `a new song does not take the place of a removed one on the way back`() {
        rig.songs("0.mp3", "1.mp3", "2.mp3", "3.mp3", "new.mp3")
        (0..3).forEach { number -> rig.andSettle { add("$number.mp3") } }
        rig.andSettle { setRepeat(RepeatMode.ALL) }
        rig.andSettle { setShuffle(true) }
        // "3.mp3" has the highest number. It must be on the way back, but not where the player is.
        do {
            toEndOfPass()
            val last = rig.currentPath
            rig.andPlay { next() }
        } while (last != "3.mp3")
        rig.andSettle { remove(rig.row("3.mp3")) }
        rig.restart()
        rig.andSettle { add("new.mp3") }
        rig.andPlay { previous() }
        assertNotEquals("new.mp3", rig.currentPath)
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
