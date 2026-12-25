package io.github.firstp1ck.quickshellmusic.playback

import io.github.firstp1ck.quickshellmusic.awaitOrFail
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch

@RunWith(RobolectricTestRunner::class)
class PlayCountTest {
    @get:Rule
    val rig = PlayerRig()

    @Test
    fun `a play counts after 10 seconds of sound`() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(9_900)
        assertEquals(0, rig.plays("A.mp3"))
        rig.listen(100)
        assertEquals(1, rig.plays("A.mp3"))
        rig.listen(30_000)
        assertEquals(1, rig.plays("A.mp3"))
    }

    @Test
    fun `pauses and buffering do not count`() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(6_000)
        rig.andSettle { pause() }
        rig.listen(20_000)
        rig.player.stop()
        rig.andPlay { play() }
        rig.listen(3_900)
        assertEquals(0, rig.plays("A.mp3"))
        rig.listen(200)
        assertEquals(1, rig.plays("A.mp3"))
    }

    @Test
    fun `seeking neither adds time nor starts another listen`() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(1_000)
        rig.andPlay { seekTo(30_000) }
        rig.listen(8_900)
        assertEquals(0, rig.plays("A.mp3"))
        rig.listen(200)
        assertEquals(1, rig.plays("A.mp3"))
        rig.andPlay { seekTo(0) }
        rig.listen(11_000)
        assertEquals(1, rig.plays("A.mp3"))
    }

    @Test
    fun `each round of a loop is a new listen and moves the Last played entry`() {
        rig.songs("A.mp3" to 12)
        rig.andSettle { setRepeat(RepeatMode.ONE) }
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(11_000)
        assertEquals(1, rig.plays("A.mp3"))
        rig.listenUntil { rig.queue.positionMs < 5_000 }
        rig.listen(11_000)
        assertEquals(2, rig.plays("A.mp3"))
        assertEquals(listOf("A.mp3"), rig.recent())
    }

    @Test
    fun `rounds of a short song do not add up`() {
        rig.songs("A.mp3" to 6)
        rig.andSettle { setRepeat(RepeatMode.ONE) }
        rig.andPlay { addAndPlay("A.mp3") }
        val listenId = rig.stored().state.listenId
        rig.listenUntil { rig.stored().state.listenId == listenId + 2 }
        assertEquals(0, rig.plays("A.mp3"))
    }

    @Test
    fun `an abrupt end while playing goes back to the last save`() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(9_900)
        rig.crash()
        rig.andPlay { play() }
        rig.listen(9_900)
        assertEquals(0, rig.plays("A.mp3"))
        rig.listen(200)
        assertEquals(1, rig.plays("A.mp3"))
    }

    @Test
    fun `an abrupt end while paused just before 10 seconds loses nothing`() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(9_800)
        rig.andSettle { pause() }
        rig.crash()
        assertEquals(0, rig.plays("A.mp3"))
        rig.andPlay { play() }
        rig.listen(100)
        assertEquals(0, rig.plays("A.mp3"))
        rig.listen(200)
        assertEquals(1, rig.plays("A.mp3"))
    }

    @Test
    fun `a counted listen is not counted again after an abrupt end or a restart`() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(10_100)
        rig.crash()
        assertEquals(1, rig.plays("A.mp3"))
        rig.andPlay { play() }
        rig.listen(11_000)
        rig.andSettle { pause() }
        rig.restart()
        rig.andPlay { play() }
        rig.listen(11_000)
        assertEquals(1, rig.plays("A.mp3"))
    }

    @Test
    fun `a listen continues after a normal restart`() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(9_800)
        rig.restart()
        rig.andPlay { play() }
        rig.listen(300)
        assertEquals(1, rig.plays("A.mp3"))
    }

    @Test
    fun `the state is saved every 15 seconds while playing`() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(14_800)
        assertEquals(10_000, rig.stored().state.positionMs)
        rig.listen(300)
        assertEquals(15_000, rig.stored().state.positionMs)
        rig.listen(15_000)
        assertEquals(30_000, rig.stored().state.positionMs)
    }

    @Test
    fun `what a full disk refused is saved with the next change`() {
        rig.songs("A.mp3", "B.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        val database = rig.app.database.openHelper.writableDatabase
        for (table in listOf("plays", "queue_entries")) {
            database.execSQL("CREATE TRIGGER no_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(FAIL, 'disk full'); END")
        }
        rig.listen(10_100)
        rig.andSettle { add("B.mp3") }
        assertEquals(0, rig.plays("A.mp3"))
        assertEquals(1, rig.stored().rows.size)

        for (table in listOf("plays", "queue_entries")) database.execSQL("DROP TRIGGER no_$table")
        rig.andSettle { pause() }
        assertEquals(1, rig.plays("A.mp3"))
        assertEquals(rig.state.queue, rig.stored().rows)
    }

    @Test
    fun `waiting for the file does not count`() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        rig.listen(6_000)
        rig.player.stop()
        val opened = CountDownLatch(1)
        rig.app.documents.onOpen = { opened.awaitOrFail() }
        rig.andSettle { play() }
        rig.listen(8_000)
        assertTrue(rig.state.buffering)
        assertEquals(6_000L, rig.queue.positionMs)

        opened.countDown()
        rig.andPlay { }
        rig.listen(3_800)
        assertEquals(0, rig.plays("A.mp3"))
        rig.listen(300)
        assertEquals(1, rig.plays("A.mp3"))
    }
}
