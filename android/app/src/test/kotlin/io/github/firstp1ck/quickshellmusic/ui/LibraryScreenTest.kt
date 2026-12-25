package io.github.firstp1ck.quickshellmusic.ui

import android.media.MediaMetadataRetriever
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import io.github.firstp1ck.quickshellmusic.read
import io.github.firstp1ck.quickshellmusic.test
import java.io.FileInputStream
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource

/** Library, Favorites, the song menu and the player bar. */
class LibraryScreenTest : ScreenTest() {
    private fun queue() = read { app.queue.load().rows.map { it.path } }

    private fun waitForQueue(vararg paths: String) = until { queue() == paths.toList() }

    private fun search(text: String) = find(hasSetTextAction()).performTextReplacement(text)

    @Test
    fun `search and sorting change the list and survive a restart`() {
        openWith("Rock/Banana.mp3", "Jazz/Cherry.mp3", "Jazz/Apple.mp3")
        row("Apple")
        assertEquals(listOf("Banana", "Cherry", "Apple"), rows("Apple", "Banana", "Cherry"))
        tap(R.string.sort_newest)
        tap(R.string.sort_title)
        until { rows("Apple", "Banana", "Cherry") == listOf("Apple", "Banana", "Cherry") }
        search("jazz")
        waitUntilGone(isRow("Banana"))
        assertEquals(listOf("Apple", "Cherry"), rows("Apple", "Banana", "Cherry"))

        restart()
        row("Cherry")
        assertEquals(listOf("Apple", "Cherry"), rows("Apple", "Banana", "Cherry"))
        find(hasSetTextAction() and hasText("jazz"))

        search("nothing like this")
        see(R.string.empty_search)
        tap(R.string.clear_search)
        row("Banana")
    }

    @Test
    fun `back clears the search and then leaves the app`() {
        openWith("A.mp3", "B.mp3")
        row("A")
        search("b")
        waitUntilGone(isRow("A"))
        back()
        row("A")
        assertFalse(activity.get().isFinishing)
        back()
        assertTrue(activity.get().isFinishing || !activity.get().hasWindowFocus())
    }

    @Test
    fun `favorites come from the star and have their own search`() {
        openWith("A.mp3", "B.mp3", "C.mp3")
        tap(text(R.string.favorite_song, "A"))
        tap(text(R.string.favorite_song, "C"))
        until { favorites().size == 2 }
        tap(R.string.favorites)
        waitUntilGone(isRow("B"))
        row("A")
        row("C")
        assertEquals(listOf("A", "C"), rows("A", "B", "C"))
        search("c")
        waitUntilGone(isRow("A"))
        tap(text(R.string.favorite_song, "C"))
        see(R.string.empty_favorites_search)
        rotate()
        find(hasContentDescription(text(R.string.favorites))).assertIsSelected()
    }

    @Test
    fun `the song menu queues, plays next and stars`() {
        openWith("A.mp3", "B.mp3", "C.mp3")
        openMenu("A")
        tap(R.string.play_now)
        waitForQueue("A.mp3")
        openMenu("B")
        tap(R.string.add_to_queue)
        see(R.string.added_to_queue)
        waitForQueue("A.mp3", "B.mp3")
        tap(text(R.string.song_menu, "C"))
        tap(R.string.play_next)
        waitForQueue("A.mp3", "C.mp3", "B.mp3")
        openMenu("B")
        assertFalse(isShown(hasText(text(R.string.remove_from_queue))))
        tap(R.string.add_to_favorites)
        until { favorites() == listOf("B.mp3") }
        openMenu("B")
        tap(R.string.remove_from_favorites)
        until { favorites().isEmpty() }
    }

    @Test
    fun `an open song menu survives a restart and back closes it`() {
        openWith("A.mp3", "B.mp3")
        openMenu("B")
        see(R.string.play_now)
        restart()
        see(R.string.play_now)
        backFromDialog()
        waitUntilGone(text(R.string.play_now))
        assertFalse(activity.get().isFinishing)
    }

    @Test
    fun `a song goes into a playlist that does not have it yet`() {
        openWith("A.mp3", "B.mp3") {
            app.playlists.create("First", listOf("A.mp3"))
            app.playlists.create("Second", listOf("B.mp3"))
        }
        openMenu("A")
        tap(R.string.add_to_playlist)
        find(hasText("First") and hasText(text(R.string.already_added))).assertIsNotEnabled()
        tap("Second")
        see(text(R.string.added_to_playlist, "Second"))
        test { assertEquals(listOf("B.mp3", "A.mp3"), playlistsByName()["Second"]) }
    }

    @Test
    fun `without playlists the menu says how to make one`() {
        openWith("A.mp3")
        openMenu("A")
        tap(R.string.add_to_playlist)
        see(R.string.no_playlists_yet)
    }

    @Test
    fun `the player bar shows and controls the current song`() {
        openWith("A.mp3", "B.mp3")
        see(R.string.nothing_queued)
        find(hasContentDescription(text(R.string.play))).assertIsNotEnabled()
        tap("A")
        waitForQueue("A.mp3")
        waitUntilGone(text(R.string.nothing_queued))
        see("0:10")
        find(hasContentDescription(text(R.string.favorite))).assertIsOff()
        tap(R.string.favorite)
        until { favorites() == listOf("A.mp3") }
        find(hasContentDescription(text(R.string.favorite)) and isToggled(ToggleableState.On))
        tap(R.string.shuffle)
        find(hasContentDescription(text(R.string.shuffle)) and isToggled(ToggleableState.On)).assertIsOn()

        for ((mode, name) in listOf(
            RepeatMode.ALL to R.string.repeat_all,
            RepeatMode.ONE to R.string.repeat_one,
            RepeatMode.OFF to R.string.repeat_off,
        )) {
            tap(R.string.repeat)
            find(hasContentDescription(text(R.string.repeat)) and hasState(text(name)))
            until { read { app.queue.load().state.repeat } == mode }
        }
    }

    @Test
    fun `a song that cannot be played is named with a reason`() {
        val tree = openWith("A.mp3")
        row("A")
        documents.nodes.remove(documents.find("A.mp3").id)
        tap("A")
        see(text(R.string.song_failed, "A"))
        assertEquals(tree, read { app.folder.folder.first() })
    }

    @Test
    fun `a success message and another tab leave the error for later`() {
        openWith("A.mp3", "B.mp3")
        row("A")
        documents.nodes.remove(documents.find("A.mp3").id)
        tap("A")
        see(text(R.string.song_failed, "A"))
        openMenu("B")
        tap(R.string.add_to_queue)
        see(R.string.added_to_queue)
        waitUntilGone(text(R.string.added_to_queue))
        see(text(R.string.song_failed, "A"))
        tap(R.string.queue)
        row("B")
        see(text(R.string.song_failed, "A"))
        tap(R.string.close)
        waitUntilGone(text(R.string.song_failed, "A"))
    }

    @Test
    fun `the list and the player bar show the same length`() {
        // The player finds ten seconds in the file, the library's tags say a little more.
        DataSource.setFileDescriptorTransform { file, _ -> String(FileInputStream(file).readBytes()) }
        ShadowMediaMetadataRetriever.addMetadata(
            DataSource.toDataSource(String(SONG)),
            MediaMetadataRetriever.METADATA_KEY_DURATION,
            "11000",
        )
        openWith("A.mp3")
        tap("A")
        waitForQueue("A.mp3")
        waitUntilGone(text(R.string.nothing_queued))
        until { compose.onAllNodesWithText("0:11").fetchSemanticsNodes().size == 2 }
        assertFalse(isShown(hasText("0:10")))
    }

    private fun tagSongs(artist: String, album: String) {
        DataSource.setFileDescriptorTransform { file, _ -> String(FileInputStream(file).readBytes()) }
        val source = DataSource.toDataSource(String(SONG))
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_ARTIST, artist)
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_ALBUM, album)
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_DURATION, "10000")
    }

    @Test
    fun `the player bar names the artist and the album`() {
        tagSongs("The Quiet Hours", "Midnight Garden")
        openWith("A.mp3")
        tap("A")
        waitForQueue("A.mp3")
        // Once in the list and once in the player.
        until { compose.onAllNodesWithText("The Quiet Hours / Midnight Garden").fetchSemanticsNodes().size == 2 }
    }

    @Test
    fun `large text puts the play count below the artist`() {
        RuntimeEnvironment.setFontScale(2f)
        tagSongs("The Quiet Hours", "Midnight Garden")
        openWith("A.mp3")
        tap(R.string.sort_songs)
        tap(R.string.sort_most_played)
        fun part(text: String) = compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        until { compose.onAllNodesWithText(plural(R.plurals.plays, 0)).fetchSemanticsNodes().isNotEmpty() }
        val artist = part("The Quiet Hours / Midnight Garden")
        val plays = part(plural(R.plurals.plays, 0))
        val length = part("0:10")
        assertTrue("$plays is not below $artist", plays.top >= artist.bottom)
        assertEquals(plays.top, length.top)
        assertEquals("The artist has the whole line", length.right, artist.right)
    }

    @Test
    fun `screen readers can open the menu without a long press`() {
        openWith("A.mp3")
        val actions = row("A").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == text(R.string.open_song_menu) }.action() }
        see(R.string.play_now)
    }

    @Test
    fun `a scrolled list stays in place after a rotation, and new results start at the top`() {
        openWith(*Array(200) { "Song ${it.toString().padStart(3, '0')}.mp3" })
        row("Song 000")
        find(hasScrollToIndexAction()).performScrollToIndex(150)
        row("Song 150")
        rotate()
        row("Song 150")
        find(hasSetTextAction()).performTextInput("song")
        row("Song 000")
    }

    @Test
    fun `the keyboard leaves room for results and the main buttons`() {
        openWith("A.mp3", "B.mp3")
        row("A")
        see(R.string.nothing_queued)
        openKeyboard(400)
        waitUntilGone(hasContentDescription(text(R.string.position)))
        find(hasContentDescription(text(R.string.play)))
        row("B").assertIsDisplayed()
        openKeyboard(700)
        waitUntilGone(hasContentDescription(text(R.string.play)))
        row("A").assertIsDisplayed()
        find(hasSetTextAction()).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land-xhdpi")
    fun `a small phone in landscape keeps every control`() {
        openWith("A.mp3")
        tap("A")
        tap(R.string.queue)
        row("A").assertIsDisplayed()
        find(hasText(text(R.string.save_queue))).assertIsDisplayed()
        for (name in listOf(R.string.position, R.string.shuffle, R.string.repeat, R.string.next, R.string.more)) {
            find(hasContentDescription(text(name))).assertIsDisplayed()
        }
    }

    private fun isToggled(state: ToggleableState) =
        SemanticsMatcher("is $state") { it.config.getOrNull(SemanticsProperties.ToggleableState) == state }

    private fun hasState(state: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)
}
