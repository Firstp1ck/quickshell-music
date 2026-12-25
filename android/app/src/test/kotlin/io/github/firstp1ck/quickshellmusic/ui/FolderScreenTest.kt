package io.github.firstp1ck.quickshellmusic.ui

import android.net.Uri
import androidx.compose.ui.test.hasText
import androidx.lifecycle.ViewModelProvider
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.library.FolderError
import io.github.firstp1ck.quickshellmusic.library.ScanResult
import io.github.firstp1ck.quickshellmusic.read
import io.github.firstp1ck.quickshellmusic.test
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog

/** First start, folder changes and playlist imports. */
class FolderScreenTest : ScreenTest() {
    private val mix = mapOf("Playlists/Mix.m3u8" to "../A.mp3\n../gone.mp3\n", "Playlists/Empty.m3u8" to "#EXTM3U\n")

    @Test
    fun `the first start leads from the folder to the songs and offers the playlists`() {
        open()
        see(R.string.setup_title)
        tap(R.string.choose_music_folder)
        pick(null)
        see(R.string.setup_title)
        tap(R.string.choose_music_folder)
        pick(folder("A.mp3", "B.mp3", texts = mix))
        see(R.string.offer_title)
        see(plural(R.plurals.offer_text, 2))
        row("A")
        tap(R.string.import_action)

        see(text(R.string.import_done, 1))
        see("Mix")
        see(plural(R.plurals.songs, 2) + ", " + plural(R.plurals.import_missing, 1))
        see(text(R.string.import_skipped, 1))
        see("Playlists/Empty.m3u8")
        see(R.string.skip_no_entries)
        rotate()
        see(text(R.string.import_done, 1))
        tap(R.string.close)
        waitUntilGone(text(R.string.import_title))
        test { assertEquals(mapOf("Mix" to listOf("A.mp3", "gone.mp3")), playlistsByName()) }
    }

    @Test
    fun `playlists are not offered again after not now, and a collection without them offers none`() {
        open()
        tap(R.string.choose_music_folder)
        pick(folder("A.mp3", texts = mix))
        see(R.string.offer_title)
        tap(R.string.not_now)
        waitUntilGone(text(R.string.offer_title))
        rotate()
        row("A")
        assertFalse(isShown(hasText(text(R.string.offer_title))))
        test { assertEquals(emptyMap<String, List<String>>(), playlistsByName()) }
    }

    @Test
    fun `a refused first folder says why and can be chosen again`() {
        open()
        tap(R.string.choose_music_folder)
        pick(folder().also { documents.nodes.remove(documents.rootNode(it).id) })
        see(R.string.error_folder_missing)
        tap(R.string.choose_music_folder)
        pick(folder("A.mp3"))
        row("A")
    }

    @Test
    fun `an empty first folder says how to get songs`() {
        open()
        tap(R.string.choose_music_folder)
        pick(folder())
        see(R.string.empty_library)
    }

    @Test
    fun `a phone without a folder picker gets an explanation`() {
        open()
        shadowOf(app).checkActivities(true)
        tap(R.string.choose_music_folder)
        see(R.string.error_no_picker)
    }

    private fun openWithData() = openWith("A.mp3", "B.mp3") {
        app.library.toggleFavorite("A.mp3")
        app.playlists.create("Evening", listOf("A.mp3"))
    }

    private fun changeFolder(tree: Uri?) {
        tap(R.string.more)
        tap(R.string.change_folder)
        pick(tree)
    }

    @Test
    fun `the same collection in another folder keeps everything`() {
        openWithData()
        row("B")
        changeFolder(folder("A.mp3", "C.mp3", name = "moved"))
        see(R.string.same_collection_text)
        rotate()
        tap(R.string.same_collection_yes)
        row("C")
        waitUntilGone(isRow("B"))
        assertEquals(listOf("A.mp3"), favorites())
        test { assertEquals(setOf("Evening"), playlistsByName().keys) }
    }

    @Test
    fun `another collection is replaced only after a second question that names what is deleted`() {
        openWithData()
        val other = folder("A.mp3", "C.mp3", name = "other")
        changeFolder(other)
        tap(R.string.same_collection_no)
        for (lost in listOf("Favorites", "Play counts", "Last played", "Playlists", "Queue")) see("• $lost")
        assertEquals(listOf("A.mp3"), favorites())
        restart()
        tap(R.string.replace_collection_confirm)
        row("C")
        waitUntilGone(isRow("B"))
        assertEquals(emptyList<String>(), favorites())
        test { assertEquals(emptySet<String>(), playlistsByName().keys) }
    }

    @Test
    fun `cancelling either question or the picker changes nothing`() {
        val tree = openWithData()
        changeFolder(null)
        val other = folder("C.mp3", name = "other")
        changeFolder(other)
        tap(R.string.cancel)
        waitUntilGone(text(R.string.same_collection_title))
        changeFolder(other)
        tap(R.string.same_collection_no)
        tap(R.string.cancel)
        waitUntilGone(text(R.string.replace_collection_title))
        row("B")
        assertEquals(tree, read { app.folder.folder.first() })
        assertEquals(listOf("A.mp3"), favorites())
    }

    @Test
    fun `choosing the current folder again asks nothing`() {
        val tree = openWithData()
        row("A")
        documents.file(tree, "New.mp3", modifiedAt = 2_000_000).content = SONG
        changeFolder(tree)
        row("New")
        assertFalse(isShown(hasText(text(R.string.same_collection_title))))
    }

    @Test
    fun `a refused change says that the folder stays`() {
        openWithData()
        changeFolder(folder(name = "empty"))
        tap(R.string.same_collection_yes)
        see(text(R.string.folder_not_changed) + " " + text(R.string.error_no_songs))
        row("B")
        tap(R.string.close)
        waitUntilGone(text(R.string.folder_not_changed))
    }

    @Test
    fun `a failed refresh says why, can be tried again and keeps the songs`() {
        val tree = openWithData()
        row("A")
        until { app.scanner.state.value is ScanResult.Finished }
        val node = documents.rootNode(tree)
        documents.nodes.remove(node.id)
        tap(R.string.more)
        tap(R.string.refresh_library)
        see(R.string.error_folder_missing)
        row("A")
        documents.nodes[node.id] = node
        tap(R.string.try_again)
        waitUntilGone(text(R.string.error_folder_missing))
    }

    @Test
    fun `the library is read once per start of the app, however often its screen opens`() {
        openWith("A.mp3") {
            // Added after the fixture's scan, so only the app's own scan at its start can find it.
            documents.file(checkNotNull(app.folder.folder.first()), "New.mp3").content = SONG
        }
        row("New")
        until { app.scanner.state.value is ScanResult.Finished }
        val scan = app.scanner.latest
        rotate()
        row("A")
        // Closing the screen does not end the app, so opening it again is no new start.
        restart()
        row("A")
        assertTrue(scan === app.scanner.latest)
    }

    /** Makes the player report that A cannot be played. */
    private fun failSongA(): Uri {
        val tree = openWith("A.mp3", "B.mp3")
        row("A")
        until { app.scanner.state.value is ScanResult.Finished }
        documents.nodes.remove(documents.find("A.mp3").id)
        tap("A")
        see(text(R.string.song_failed, "A"))
        return tree
    }

    private fun menu(entry: Int) {
        tap(R.string.more)
        tap(entry)
    }

    @Test
    fun `a refresh that fails is not hidden by an old song error`() {
        val tree = failSongA()
        documents.nodes.remove(documents.rootNode(tree).id)
        menu(R.string.refresh_library)
        see(R.string.error_folder_missing)
        tap(R.string.close)
        waitUntilGone(text(R.string.error_folder_missing))
        compose.waitForIdle()
        assertFalse(isShown(hasText(text(R.string.song_failed, "A"))))
    }

    @Test
    fun `an open folder error is shown before a song error`() {
        val tree = openWith("A.mp3")
        row("A")
        until { app.scanner.state.value is ScanResult.Finished }
        val root = documents.rootNode(tree)
        documents.nodes.remove(root.id)
        menu(R.string.refresh_library)
        see(R.string.error_folder_missing)
        documents.nodes[root.id] = root
        documents.nodes.remove(documents.find("A.mp3").id)
        tap("A")
        val model = ViewModelProvider(activity.get())[MusicViewModel::class.java]
        until { model.notices.value.error != null }
        compose.waitForIdle()
        assertTrue(isShown(hasText(text(R.string.error_folder_missing))))
        assertFalse(isShown(hasText(text(R.string.song_failed, "A"))))
        tap(R.string.close)
        see(text(R.string.song_failed, "A"))
    }

    @Test
    fun `importing playlists clears an old song error`() {
        failSongA()
        menu(R.string.import_playlists)
        see(R.string.import_nothing_found)
        tap(R.string.close)
        waitUntilGone(text(R.string.import_title))
        assertFalse(isShown(hasText(text(R.string.song_failed, "A"))))
    }

    @Test
    fun `changing the folder clears an old song error`() {
        val tree = failSongA()
        documents.file(tree, "New.mp3", modifiedAt = 2_000_000).content = SONG
        menu(R.string.change_folder)
        pick(tree)
        row("New")
        assertFalse(isShown(hasText(text(R.string.song_failed, "A"))))
    }

    @Test
    fun `an import without files or into a broken folder says what to do`() {
        val tree = openWithData()
        tap(R.string.more)
        tap(R.string.import_playlists)
        see(R.string.import_nothing_found)
        tap(R.string.close)
        documents.nodes.remove(documents.rootNode(tree).id)
        tap(R.string.more)
        tap(R.string.import_playlists)
        see(R.string.error_folder_missing)
    }

    @Test
    fun `nothing private is logged`() {
        openWith("Secret/hidden.mp3") { app.playlists.create("confidential", listOf("Secret/hidden.mp3")) }
        openMenu("hidden")
        tap(R.string.play_now)
        tap(R.string.playlists)
        row("confidential")
        restart()
        row("confidential")
        val lines = ShadowLog.getLogs().map { it.tag + it.msg }
        for (word in listOf("Secret", "hidden", "confidential")) {
            assertEquals(emptyList<String>(), lines.filter { word in it })
        }
    }

    @Test
    fun `every error has its own message`() {
        assertEquals(FolderError.entries.size, FolderError.entries.map { it.message }.toSet().size)
    }
}
