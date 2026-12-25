package io.github.firstp1ck.quickshellmusic.playback

import android.os.Looper
import io.github.firstp1ck.quickshellmusic.awaitOrFail
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.FileNotFoundException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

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

    @Test
    fun `a file that does not answer holds up neither pause nor later commands for long`() {
        rig.songs("A.mp3", "B.mp3", "C.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        val id = rig.playlist("B.mp3")
        val answered = CountDownLatch(1)
        rig.app.documents.onOpen = { if (it.name == "B.mp3") answered.awaitOrFail() }
        rig.queue.playPlaylist(id)
        rig.until { rig.app.documents.opened.last() == "B.mp3" }
        rig.queue.pause()
        rig.until { !rig.queue.isWanted }
        rig.queue.add("C.mp3")

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OPEN_FILES_MS))
        rig.until { rig.queued == listOf("A.mp3", "C.mp3") }
        assertFalse(rig.queue.isWanted)
        rig.andPlay { play() }
        assertEquals("A.mp3", rig.currentPath)
        // The answer comes after other commands, so the playlist does not interrupt them.
        answered.countDown()
        rig.listen(1_000)
        assertEquals(listOf("A.mp3", "C.mp3"), rig.queued)
        assertEquals(emptyList<PlayerEvent>(), rig.events)
    }

    /** Taps a playlist whose only file does not answer in time, and expects that nothing changed. */
    private fun tapSlowPlaylist(answer: () -> Unit) {
        rig.songs("A.mp3", "B.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        val id = rig.playlist("B.mp3")
        rig.app.documents.onOpen = { if (it.name == "B.mp3") answer() }
        rig.queue.playPlaylist(id)
        rig.until { rig.app.documents.opened.last() == "B.mp3" }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OPEN_FILES_MS))
        rig.andSettle { saveNow() }
        assertEquals(listOf("A.mp3"), rig.queued)
        assertTrue(rig.player.isPlaying)
    }

    @Test
    fun `a slow file starts its playlist once it opens`() {
        val answered = CountDownLatch(1)
        tapSlowPlaylist { answered.awaitOrFail() }
        answered.countDown()
        rig.until { rig.currentPath == "B.mp3" }
        rig.andPlay { }
        assertEquals(listOf("B.mp3"), rig.queued)
    }

    @Test
    fun `a slow file also starts its playlist when it was tapped while the app started`() {
        rig.songs("A.mp3", "B.mp3")
        rig.andSettle { add("A.mp3") }
        val id = rig.playlist("B.mp3")
        val answered = CountDownLatch(1)
        rig.app.documents.onOpen = { if (it.name == "B.mp3") answered.awaitOrFail() }
        rig.app.documents.opened.clear()
        var isCollectionKnown = false
        val watching = CoroutineScope(Dispatchers.Main)
        rig.restart(whileStarting = {
            playPlaylist(id)
            // Asked after the player, so the player has its answer by then.
            watching.launch {
                rig.app.queue.collection.first()
                isCollectionKnown = true
            }
        })
        rig.until { isCollectionKnown && rig.app.documents.opened.lastOrNull() == "B.mp3" }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OPEN_FILES_MS))
        rig.andSettle { saveNow() }
        assertEquals(listOf("A.mp3"), rig.queued)
        answered.countDown()
        rig.until { rig.currentPath == "B.mp3" }
        rig.andPlay { }
        assertEquals(listOf("B.mp3"), rig.queued)
    }

    @Test
    fun `a file that opens during the change to another collection starts nothing`() {
        val answered = CountDownLatch(1)
        tapSlowPlaylist { answered.awaitOrFail() }
        rig.inBackground { rig.queue.stopForFolderChange() }
        answered.countDown()
        idleForAMoment()
        rig.andSettle { saveNow() }
        assertFalse(rig.queue.isWanted)
        assertEquals(listOf("A.mp3"), rig.queued)
    }

    @Test
    fun `another collection ends a late start`() {
        val answered = CountDownLatch(1)
        var asked = false
        tapSlowPlaylist {
            // The scan of the other folder opens its files, too.
            if (!asked) {
                asked = true
                answered.awaitOrFail()
            }
        }
        val other = rig.app.documents.root("other")
        rig.addFile(other, "B.mp3", 60)
        rig.choose(other, NewFolder.DIFFERENT_COLLECTION)
        rig.until { rig.queued.isEmpty() }
        answered.countDown()
        rig.andSettle { saveNow() }
        rig.listen(1_000)
        assertEquals(emptyList<String>(), rig.queued)
        assertEquals(emptyList<PlayerEvent>(), rig.events)
    }

    @Test
    fun `the queue stays when a slow file cannot be opened in the end`() {
        val answered = CountDownLatch(1)
        tapSlowPlaylist {
            answered.awaitOrFail()
            throw FileNotFoundException()
        }
        answered.countDown()
        rig.until { rig.events.isNotEmpty() }
        assertEquals(listOf(PlayerEvent.NothingToPlay), rig.events)
        assertEquals(listOf("A.mp3"), rig.queued)
        assertTrue(rig.player.isPlaying)
    }

    @Test
    fun `the queue stays when a file never answers`() {
        val answered = CountDownLatch(1)
        tapSlowPlaylist { answered.awaitOrFail() }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OPEN_FILES_LATE_MS))
        rig.until { rig.events.isNotEmpty() }
        assertEquals(listOf(PlayerEvent.NothingToPlay), rig.events)
        assertEquals(listOf("A.mp3"), rig.queued)
        answered.countDown()
    }

    @Test
    fun `a seek that waited does not move the song that came meanwhile`() {
        rig.songs("A.mp3", "B.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        val id = rig.playlist("B.mp3")
        val opened = CountDownLatch(1)
        rig.app.documents.onOpen = { if (it.name == "B.mp3") opened.awaitOrFail() }
        rig.queue.playPlaylist(id)
        rig.queue.seekTo(30_000, rig.row("A.mp3"))
        opened.countDown()
        rig.until { rig.currentPath == "B.mp3" }
        rig.andPlay { }
        assertTrue(rig.queue.positionMs < 30_000)
        rig.andPlay { seekTo(30_000, rig.row("B.mp3")) }
        assertTrue(rig.queue.positionMs >= 30_000)
    }

    @Test
    fun `a song that cannot be opened is tried once, however often it is listed`() {
        rig.songs("A.mp3")
        val id = rig.playlist(*Array(500) { "A.mp3" })
        rig.app.documents.opened.clear()
        rig.app.documents.onOpen = { throw FileNotFoundException() }
        rig.queue.playPlaylist(id)
        rig.until { rig.events.size == 1 }
        assertEquals(listOf("A.mp3"), rig.app.documents.opened.toList())
    }

    @Test
    fun `a playlist starts from the new place when the folder moves meanwhile`() {
        rig.songs("A.mp3", "B.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        val id = rig.playlist("B.mp3")
        val old = rig.app.documents.find("B.mp3")
        val moved = rig.app.documents.root("moved")
        rig.addFile(moved, "A.mp3", 60)
        rig.addFile(moved, "B.mp3", 60)
        val gone = CountDownLatch(1)
        rig.app.documents.onOpen = {
            if (it === old) {
                gone.awaitOrFail()
                throw FileNotFoundException()
            }
        }
        rig.app.documents.opened.clear()
        rig.queue.playPlaylist(id)
        rig.until { rig.app.documents.opened.isNotEmpty() }
        rig.inBackground { rig.app.choose(moved, NewFolder.SAME_COLLECTION) }
        gone.countDown()
        rig.until { rig.queued == listOf("B.mp3") }
        rig.andPlay { }
        assertEquals(emptyList<PlayerEvent>(), rig.events)
    }

    /**
     * Moves the folder while a playlist waits longer than usual.
     *
     * @param before what the old file answers in the end
     * @param after what the file in the new place answers
     * @param meanwhile runs after the move, before the old file answers
     */
    private fun moveDuringLateStart(before: () -> Unit, after: () -> Unit, meanwhile: () -> Unit = { }) {
        val answered = CountDownLatch(1)
        val moved = rig.app.documents.root("moved")
        rig.addFile(moved, "A.mp3", 60)
        rig.addFile(moved, "B.mp3", 60)
        var asked = false
        tapSlowPlaylist {
            if (!asked) {
                asked = true
                answered.awaitOrFail()
                before()
            } else {
                after()
            }
        }
        rig.inBackground { rig.app.choose(moved, NewFolder.SAME_COLLECTION) }
        meanwhile()
        answered.countDown()
    }

    @Test
    fun `a late start does not trust a file from before the folder moved`() {
        moveDuringLateStart(before = { }, after = { throw FileNotFoundException() })
        rig.until { rig.events.isNotEmpty() }
        assertEquals(listOf(PlayerEvent.NothingToPlay), rig.events)
        assertEquals(listOf("A.mp3"), rig.queued)
    }

    @Test
    fun `a late start finds its file after the folder moved`() {
        moveDuringLateStart(before = { throw FileNotFoundException() }, after = { })
        rig.until { rig.queued == listOf("B.mp3") }
        rig.andPlay { }
        assertEquals(emptyList<PlayerEvent>(), rig.events)
    }

    /** Moves the folder while a playlist waits longer than usual, and waits until the file in the new place is tried. */
    private fun waitForMovedFile(answered: CountDownLatch, meanwhile: () -> Unit = { }) {
        val asked = CountDownLatch(1)
        moveDuringLateStart(
            before = { throw FileNotFoundException() },
            after = {
                asked.countDown()
                answered.awaitOrFail()
            },
            meanwhile,
        )
        rig.until { asked.count == 0L }
    }

    @Test
    fun `leaving the screen also waits for a file that is slow again after the folder moved`() {
        val answered = CountDownLatch(1)
        var finished = false
        waitForMovedFile(answered) {
            CoroutineScope(Dispatchers.Main).launch {
                rig.queue.awaitCommands()
                finished = true
            }
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OPEN_FILES_MS + 1_000))
        rig.andSettle { saveNow() }
        assertFalse(finished)
        answered.countDown()
        rig.until { finished }
        assertEquals(listOf("B.mp3"), rig.queued)
    }

    @Test
    fun `a command cancels a late start that tries the file in the new place`() {
        val answered = CountDownLatch(1)
        waitForMovedFile(answered)
        rig.queue.add("A.mp3")
        answered.countDown()
        rig.until { rig.queued.size == 2 }
        rig.andSettle { saveNow() }
        assertEquals(listOf("A.mp3", "A.mp3"), rig.queued)
    }

    @Test
    fun `a folder move gives a late start no more time`() {
        val answered = CountDownLatch(1)
        val moved = rig.app.documents.root("moved")
        rig.addFile(moved, "A.mp3", 60)
        rig.addFile(moved, "B.mp3", 60)
        var asked = false
        tapSlowPlaylist {
            if (!asked) {
                asked = true
                answered.awaitOrFail()
            }
        }
        rig.inBackground { rig.app.choose(moved, NewFolder.SAME_COLLECTION) }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OPEN_FILES_LATE_MS))
        rig.until { rig.events.isNotEmpty() || rig.queued != listOf("A.mp3") }
        answered.countDown()
        rig.andSettle { saveNow() }
        assertEquals(listOf(PlayerEvent.NothingToPlay), rig.events)
        assertEquals(listOf("A.mp3"), rig.queued)
    }

    @Test
    fun `a database that is busy after the file has opened gives a start no more time`() {
        rig.songs("A.mp3", "B.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        val id = rig.playlist("B.mp3")
        val busy = CountDownLatch(1)
        val free = CountDownLatch(1)
        rig.app.documents.onOpen = {
            if (it.name == "B.mp3" && busy.count > 0) {
                thread { keepDatabaseBusy(busy, free) }
                busy.awaitOrFail()
            }
        }
        rig.queue.playPlaylist(id)
        rig.until { busy.count == 0L }
        // Nothing shows that the main thread knows the answer and waits for the database.
        idleForAMoment()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OPEN_FILES_MS + OPEN_FILES_LATE_MS))
        free.countDown()
        rig.until { rig.events.isNotEmpty() || rig.queued != listOf("A.mp3") }
        rig.andSettle { saveNow() }
        assertEquals(listOf(PlayerEvent.NothingToPlay), rig.events)
        assertEquals(listOf("A.mp3"), rig.queued)
    }

    @Test
    fun `a database that is busy at the tap gives a start no more time`() {
        rig.songs("A.mp3", "B.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
        val id = rig.playlist("B.mp3")
        val busy = CountDownLatch(1)
        val free = CountDownLatch(1)
        thread { keepDatabaseBusy(busy, free) }
        busy.awaitOrFail()
        rig.queue.playPlaylist(id)
        idleForAMoment()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OPEN_FILES_MS + OPEN_FILES_LATE_MS))
        free.countDown()
        rig.until { rig.events.isNotEmpty() || rig.queued != listOf("A.mp3") }
        rig.andSettle { saveNow() }
        assertEquals(listOf(PlayerEvent.NothingToPlay), rig.events)
        assertEquals(listOf("A.mp3"), rig.queued)
    }

    private fun keepDatabaseBusy(busy: CountDownLatch, free: CountDownLatch) {
        val database = rig.app.database.openHelper.writableDatabase
        database.beginTransaction()
        busy.countDown()
        free.await()
        database.endTransaction()
    }

    /** Gives other threads time for an answer that nothing announces. */
    private fun idleForAMoment() = repeat(40) {
        Thread.sleep(5)
        shadowOf(Looper.getMainLooper()).idle()
    }
}
