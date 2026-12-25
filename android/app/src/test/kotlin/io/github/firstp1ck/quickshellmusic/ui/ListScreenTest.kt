package io.github.firstp1ck.quickshellmusic.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.data.PlaybackState
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.playback.PlaybackClient
import io.github.firstp1ck.quickshellmusic.playback.PlayerRig
import io.github.firstp1ck.quickshellmusic.playback.QueueRow
import io.github.firstp1ck.quickshellmusic.read
import io.github.firstp1ck.quickshellmusic.test
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Queue, Playlists, Last played and Licenses. */
class ListScreenTest : ScreenTest() {
    private fun queue() = read { app.queue.load().rows.map { it.path } }

    private suspend fun queued(vararg paths: String, repeat: RepeatMode = RepeatMode.OFF) {
        val collection = app.queue.load().collection
        val rows = paths.mapIndexed { index, path -> QueueRow(index + 1L, path, index) }
        app.queue.save(collection, rows, PlaybackState(currentRowId = 1, repeat = repeat))
    }

    private val isCurrent =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, app.getString(R.string.current_song))

    private val position = hasContentDescription(app.getString(R.string.position))

    private fun menuOf(index: Int) = compose.onAllNodes(isRow("A"))[index]
        .performSemanticsAction(SemanticsActions.OnLongClick)

    @Test
    fun `the queue tells the same song's rows apart`() {
        openWith("A.mp3", "B.mp3") { queued("A.mp3", "B.mp3", "A.mp3") }
        tap(R.string.queue)
        row("A")
        assertEquals(listOf("A", "B", "A"), rows("A", "B"))
        compose.onAllNodes(isRow("A") and isCurrent).fetchSemanticsNodes().let { assertEquals(1, it.size) }

        menuOf(0)
        see(R.string.play_now)
        assertFalse(isShown(hasText(text(R.string.play_next))))
        backFromDialog()
        waitUntilGone(text(R.string.play_now))
        menuOf(1)
        tap(R.string.play_next)
        until { rows("A", "B") == listOf("A", "A", "B") }
        menuOf(1)
        tap(R.string.remove_from_queue)
        until { rows("A", "B") == listOf("A", "B") }
        assertEquals(listOf("A.mp3", "B.mp3"), queue())
    }

    @Test
    fun `a drag does not seek the same song queued after itself`() = dragAcrossSongs("A.mp3", "A.mp3")

    @Test
    fun `a drag does not seek the next song of the same length`() = dragAcrossSongs("A.mp3", "B.mp3")

    @Test
    fun `a drag does not seek the next song of another length`() = dragAcrossSongs("A.mp3", "Long.mp3")

    /** Drags on the first row and releases after the player has moved on to the second. */
    private fun dragAcrossSongs(first: String, second: String) {
        openWith("A.mp3", "B.mp3", files = {
            documents.find("A.mp3").content = PlayerRig.wav(100)
            documents.find("B.mp3").content = PlayerRig.wav(100)
            documents.file(it, "Long.mp3").content = PlayerRig.wav(200)
        }) {
            // Robolectric plays a song at once. It has to stay the current one until it is paused.
            queued(first, second, repeat = RepeatMode.ONE)
        }
        tap(R.string.play)
        tap(R.string.pause)
        see("1:40")
        // Without this, a gesture that never seeks would pass the test.
        find(position).performTouchInput { swipe(centerLeft, center) }
        until { read { app.queue.load() }.state.positionMs > 30_000 }

        find(position).performTouchInput {
            down(center)
            moveTo(percentOffset(0.8f, 0.5f))
        }
        // Removing the current row moves the player on and leaves it paused, so the position stays put.
        val other = PlaybackClient(app)
        compose.runOnIdle {
            other.connect()
            other.remove(1)
        }
        until { read { app.queue.load() }.state.currentRowId == 2L }
        see("0:00")
        find(position).performTouchInput {
            moveTo(percentOffset(0.7f, 0.5f))
            up()
        }
        compose.waitForIdle()
        see("0:00")
        compose.runOnIdle { other.disconnect() }
    }

    @Test
    fun `save queue does not save a queue that is gone`() {
        openWith("A.mp3") { queued("A.mp3") }
        tap(R.string.queue)
        row("A")
        // As right after a change to another collection, which the player has not heard of yet.
        test { app.queue.save(app.queue.load().collection, emptyList(), PlaybackState()) }
        tap(R.string.save_queue)
        find(hasSetTextAction()).performTextReplacement("Old")
        find(hasText(text(R.string.save)) and hasClickAction()).performClick()
        see(R.string.playlist_no_songs)
        test { assertEquals(emptySet<String>(), playlistsByName().keys) }
    }

    @Test
    fun `save queue waits while the folder changes`() {
        val tree = openWith("A.mp3") { queued("A.mp3") }
        val stopped = CompletableDeferred<Unit>()
        app.stopPlayback = { stopped.await() }
        tap(R.string.queue)
        row("A")
        tap(R.string.save_queue)
        find(hasSetTextAction()).performTextReplacement("Kept")
        val save = hasText(text(R.string.save)) and hasClickAction()
        find(save).assertIsEnabled()

        app.collection.change(tree, NewFolder.DIFFERENT_COLLECTION)
        see(R.string.checking_folder)
        find(save).assertIsNotEnabled()
        find(hasSetTextAction()).performImeAction()
        compose.waitForIdle()
        test { assertEquals(emptySet<String>(), playlistsByName().keys) }
        backFromDialog()
        find(hasText(text(R.string.save_queue))).assertIsNotEnabled()

        stopped.complete(Unit)
        waitUntilGone(text(R.string.checking_folder))
    }

    @Test
    fun `the queue keeps showing its start when the first song moves to the end`() {
        val songs = Array(40) { "Song ${it.toString().padStart(2, '0')}.mp3" }
        openWith(*songs) { queued(*songs) }
        tap(R.string.queue)
        row("Song 00")
        tap(R.string.repeat)
        tap(R.string.next)
        waitUntilGone(isRow("Song 00"))
        // Robolectric plays a song at once, so any of the next songs can be the current one by now.
        find(isCurrent)
    }

    @Test
    fun `the queue is saved as a playlist under a free name`() {
        openWith("A.mp3", "B.mp3") {
            queued("A.mp3", "B.mp3")
            app.playlists.create("Taken", listOf("B.mp3"))
        }
        tap(R.string.queue)
        row("A")
        tap(R.string.save_queue)
        find(hasSetTextAction()).performTextReplacement("Taken")
        tap(R.string.save)
        see(R.string.playlist_name_taken)
        find(hasSetTextAction()).performTextReplacement(".hidden")
        tap(R.string.save)
        see(R.string.playlist_invalid_name)
        rotate()
        find(hasSetTextAction() and hasText(".hidden")).performTextReplacement(" Free ")
        tap(R.string.save)
        see(text(R.string.queue_saved, "Free"))
        test { assertEquals(listOf("A.mp3", "B.mp3"), playlistsByName()["Free"]) }
    }

    @Test
    fun `playlists open one at a time and show missing songs, which can be removed`() {
        openWith("A.mp3", "B.mp3") {
            app.playlists.create("One", listOf("A.mp3", "B.mp3"))
            app.playlists.create("Two", listOf("B.mp3"))
        }
        val gone = documents.find("A.mp3")
        documents.remove(gone)
        test { app.scanner.start().await() }
        tap(R.string.playlists)
        tap("One")
        row("B")
        find(hasText("A") and hasText(text(R.string.missing_song)))
        restart()
        find(hasText("A") and hasText(text(R.string.missing_song)))
        openMenu("A")
        see(R.string.remove_from_playlist)
        rotate()
        see(R.string.remove_from_playlist)
        // After a restart the list that was seen is gone, so the menu does not come back.
        restart()
        find(hasText("A") and hasText(text(R.string.missing_song)))
        compose.waitForIdle()
        assertFalse(isShown(hasText(text(R.string.remove_from_playlist))))
        openMenu("A")
        see(R.string.remove_from_playlist)
        assertFalse(isShown(hasText(text(R.string.play_next))))
        tap(R.string.remove_from_playlist)
        waitUntilGone(isRow("A"))
        test { assertEquals(listOf("B.mp3"), playlistsByName()["One"]) }

        tap("Two")
        until { compose.onAllNodesWithText("B").fetchSemanticsNodes().size == 1 }
        tap("Two")
        waitUntilGone(isRow("B"))
    }

    @Test
    fun `a playlist plays from the start and from a song`() {
        openWith("A.mp3", "B.mp3", "C.mp3") { app.playlists.create("Mix", listOf("C.mp3", "A.mp3", "B.mp3")) }
        tap(R.string.playlists)
        tap(text(R.string.play_playlist, "Mix"))
        until { queue() == listOf("C.mp3", "A.mp3", "B.mp3") }
        tap("Mix")
        openMenu("B")
        tap(R.string.play_from_here)
        // All songs are queued, and playing starts at this one.
        until { read { app.queue.load() }.let { it.rows.size == 3 && it.rows.find { row -> row.id == it.state.currentRowId }?.path == "B.mp3" } }
    }

    @Test
    fun `a shuffled playlist turns shuffle on`() {
        openWith("A.mp3", "B.mp3") { app.playlists.create("Mix", listOf("A.mp3", "B.mp3")) }
        tap(R.string.playlists)
        tap(text(R.string.shuffle_playlist, "Mix"))
        until { read { app.queue.load() }.let { it.state.shuffle && it.rows.size == 2 } }
    }

    @Test
    fun `a playlist without present songs leaves the queue and says why`() {
        openWith("A.mp3", texts = mapOf("Lost.m3u8" to "gone.mp3")) {
            queued("A.mp3")
            app.playlistImporter.importAll()
        }
        tap(R.string.playlists)
        tap(text(R.string.play_playlist, "Lost"))
        see(R.string.nothing_to_play)
        assertEquals(listOf("A.mp3"), queue())
    }

    @Test
    fun `a playlist is deleted only after a confirmation`() {
        openWith("A.mp3") { app.playlists.create("Mix", listOf("A.mp3")) }
        tap(R.string.playlists)
        tap("Mix")
        tap(text(R.string.delete_playlist, "Mix"))
        tap(R.string.cancel)
        waitUntilGone(text(R.string.delete_playlist_title))
        test { assertEquals(setOf("Mix"), playlistsByName().keys) }
        tap(text(R.string.delete_playlist, "Mix"))
        restart()
        see(text(R.string.delete_playlist_text, "Mix"))
        tap(R.string.delete)
        see(R.string.empty_playlists)
        test { assertEquals(emptySet<String>(), playlistsByName().keys) }
    }

    @Test
    fun `last played shows the newest first and keeps repeated and missing songs`() {
        openWith("A.mp3", "B.mp3") {
            val state = app.queue.load()
            for ((time, path) in listOf("A.mp3", "B.mp3", "gone.mp3", "A.mp3").withIndex()) {
                app.history.recordPlay(state.collection, path, 1_000L + time, state.state.copy(listenId = time + 1L, counted = true))
            }
        }
        tap(R.string.last_played)
        row("B")
        assertEquals(listOf("A", "B", "A"), rows("A", "B"))
    }

    @Test
    fun `licenses open from the menu and back returns`() {
        openWith("A.mp3")
        tap(R.string.queue)
        tap(R.string.more)
        tap(R.string.licenses)
        see("MIT License")
        restart()
        see("MIT License")
        back()
        find(hasContentDescription(text(R.string.queue)))
        see(R.string.empty_queue)
    }
}
