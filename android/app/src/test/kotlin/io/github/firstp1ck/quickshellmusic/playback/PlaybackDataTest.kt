package io.github.firstp1ck.quickshellmusic.playback

import io.github.firstp1ck.quickshellmusic.TestApp
import io.github.firstp1ck.quickshellmusic.data.PlaybackState
import io.github.firstp1ck.quickshellmusic.data.QueueEntryRow
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.test
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlaybackDataTest {
    @get:Rule
    val app = TestApp()

    private fun listen(id: Long) = PlaybackState(listenId = id, counted = true)

    private suspend fun recent() = app.history.recent.first().map { it.path to it.playedAt }

    @Test
    fun `restores duplicate songs, both orders and the state`() = test {
        val rows = listOf(QueueRow(5, "A", 2), QueueRow(2, "B", 0), QueueRow(9, "A", 1))
        val state = PlaybackState(
            currentRowId = 9, positionMs = 1234, shuffle = true, repeat = RepeatMode.ONE,
            listenId = 4, listenedMs = 900,
        )
        assertTrue(app.queue.save(0, rows, state))
        val saved = app.queue.load()
        assertEquals(SavedQueue(0, rows, state), saved)
        assertEquals(10, saved.nextRowId)

        // Moving rows swaps positions that must stay unique.
        val moved = listOf(QueueRow(9, "A", 0), QueueRow(5, "A", 1), QueueRow(2, "B", 2))
        assertTrue(app.queue.save(0, moved, state))
        assertEquals(moved, app.queue.load().rows)
        assertTrue(app.queue.save(0, emptyList(), state.copy(currentRowId = null)))
        assertEquals(SavedQueue(0, emptyList(), state.copy(currentRowId = null)), app.queue.load())
    }

    @Test
    fun `rejects a queue that cannot be restored`() = test {
        val broken = listOf(
            listOf(QueueRow(1, "A", 0), QueueRow(1, "B", 1)),
            listOf(QueueRow(1, "A", 0), QueueRow(2, "B", 0)),
            listOf(QueueRow(1, "A", 0), QueueRow(2, "B", 2)),
        )
        for (rows in broken) {
            assertThrows(IllegalArgumentException::class.java) { test { app.queue.save(0, rows, PlaybackState()) } }
        }
        assertThrows(IllegalArgumentException::class.java) {
            test { app.queue.save(0, listOf(QueueRow(1, "A", 0)), PlaybackState(currentRowId = 2)) }
        }
        assertFalse(app.queue.saveState(0, PlaybackState(currentRowId = 2)))
        assertThrows(IllegalArgumentException::class.java) { PlaybackState(positionMs = -1) }
        assertThrows(IllegalArgumentException::class.java) { PlaybackState(id = 2) }
    }

    @Test
    fun `repairs a stored shuffle order with gaps`() = test {
        app.database.queue().insert(
            listOf(QueueEntryRow(1, "A", 0, 7), QueueEntryRow(2, "B", 3, -1), QueueEntryRow(3, "C", 5, 4)),
        )
        assertEquals(listOf(QueueRow(1, "A", 2), QueueRow(2, "B", 0), QueueRow(3, "C", 1)), app.queue.load().rows)
    }

    @Test
    fun `a play is counted once together with its mark`() = test {
        app.collection("A.mp3")
        val collection = app.queue.load().collection
        assertTrue(app.queue.save(collection, listOf(QueueRow(1, "A.mp3", 0)), PlaybackState(1, 1, listenId = 1)))
        val counted = PlaybackState(currentRowId = 1, positionMs = 10_000, listenId = 1, listenedMs = 10_000, counted = true)

        assertTrue(app.history.recordPlay(collection, "A.mp3", 100, counted))
        assertFalse(app.history.recordPlay(collection, "A.mp3", 200, counted))
        assertEquals(counted, app.queue.load().state)
        assertEquals(listOf("A.mp3" to 100L), recent())

        assertTrue(app.history.recordPlay(collection, "A.mp3", 300, counted.copy(listenId = 2)))
        assertEquals(listOf("A.mp3" to 300L), recent())
        assertEquals(2 to 300L, app.library.songs.first().single().let { it.plays to it.lastPlayedAt })
        assertThrows(IllegalArgumentException::class.java) {
            test { app.history.recordPlay(collection, "A.mp3", 1, PlaybackState()) }
        }
    }

    @Test
    fun `a late save neither removes the counted mark nor returns to an older listen`() = test {
        val delayed = PlaybackState(positionMs = 9_000, listenId = 1, listenedMs = 9_000)
        assertTrue(app.history.recordPlay(0, "A", 100, listen(1)))
        assertTrue(app.queue.saveState(0, delayed))
        assertTrue(app.queue.load().state.counted)

        val next = PlaybackState(positionMs = 1, listenId = 2)
        assertTrue(app.queue.saveState(0, next))
        assertFalse(app.queue.saveState(0, delayed))
        assertFalse(app.queue.save(0, listOf(QueueRow(1, "A", 0)), delayed))
        assertEquals(SavedQueue(0, emptyList(), next), app.queue.load())
    }

    @Test
    fun `a late save does not reach a new collection`() = test {
        app.collection("old.mp3", name = "old")
        val old = app.queue.load().collection
        val new = app.documents.root("new").also { app.documents.file(it, "new.mp3") }
        app.choose(new, NewFolder.DIFFERENT_COLLECTION)
        val cleared = app.queue.load()

        assertFalse(app.queue.saveState(old, PlaybackState(positionMs = 5)))
        assertFalse(app.queue.save(old, listOf(QueueRow(1, "old.mp3", 0)), PlaybackState(currentRowId = 1)))
        assertFalse(app.history.recordPlay(old, "old.mp3", 100, listen(1)))
        assertEquals(cleared, app.queue.load())
        assertEquals(emptyList<Any>(), recent())
    }

    @Test
    fun `last played merges direct repeats and keeps 100 entries`() = test {
        var listen = 0L
        suspend fun play(path: String, at: Long) = assertTrue(app.history.recordPlay(0, path, at, listen(++listen)))
        play("A", 1)
        play("A", 2)
        play("B", 3)
        play("A", 4)
        assertEquals(listOf("A" to 4L, "B" to 3L, "A" to 2L), recent())

        for (i in 1..99L) play("song $i", 10 + i)
        assertEquals(100, recent().size)
        assertEquals("song 99" to 109L, recent().first())
        assertEquals("A" to 4L, recent().last())
    }

    @Test
    fun `only library songs can become favorites`() = test {
        app.collection("A.mp3")
        assertTrue(app.library.toggleFavorite("A.mp3"))
        assertTrue(app.library.songs.first().single().favorite)
        assertTrue(app.library.toggleFavorite("A.mp3"))
        assertFalse(app.library.songs.first().single().favorite)
        assertFalse(app.library.toggleFavorite("gone.mp3"))
    }

    @Test
    fun `saves continue when the same collection is in a new place`() = test {
        app.collection("A.mp3", name = "old")
        val before = app.queue.load().collection
        val new = app.documents.root("new").also { app.documents.file(it, "A.mp3") }
        app.choose(new, NewFolder.SAME_COLLECTION)

        assertTrue(app.queue.save(before, listOf(QueueRow(1, "A.mp3", 0)), PlaybackState(currentRowId = 1)))
        assertTrue(app.queue.saveState(before, PlaybackState(currentRowId = 1, positionMs = 5)))
        assertTrue(app.history.recordPlay(before, "A.mp3", 100, listen(1)))
    }

    @Test
    fun `songs are found by path in any number`() = test {
        val tree = app.collection("A.mp3", "B.mp3")
        val many = listOf("A.mp3") + List(40_000) { "gone $it.mp3" } + "B.mp3"
        assertEquals(setOf("A.mp3", "B.mp3"), app.library.documentUris(many).keys)

        assertEquals("A.mp3", app.library.song("A.mp3").first()!!.path)
        app.library.toggleFavorite("A.mp3")
        assertEquals(app.library.songs.first().first(), app.library.song("A.mp3").first())
        app.documents.remove(app.documents.nodes.values.single { it.name == "A.mp3" && it.parent === app.documents.rootNode(tree) })
        app.scan()
        assertEquals(null, app.library.song("A.mp3").first())
    }
}
