package io.github.firstp1ck.quickshellmusic.library

import android.net.Uri
import io.github.firstp1ck.quickshellmusic.FakeDocuments
import io.github.firstp1ck.quickshellmusic.TestApp
import io.github.firstp1ck.quickshellmusic.data.LibraryRow
import io.github.firstp1ck.quickshellmusic.data.PlaybackState
import io.github.firstp1ck.quickshellmusic.playback.QueueRow
import io.github.firstp1ck.quickshellmusic.playback.SavedQueue
import io.github.firstp1ck.quickshellmusic.awaitOrFail
import io.github.firstp1ck.quickshellmusic.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch

@RunWith(RobolectricTestRunner::class)
class FolderRepositoryTest {
    @get:Rule
    val app = TestApp()

    /** Everything the user would lose. */
    private data class Data(
        val folder: Uri?,
        val songs: List<Song>,
        val playlists: Any,
        val plays: Any,
        val queue: Any,
    )

    private suspend fun data() = Data(
        app.folder.folder.first(),
        app.library.songs.first(),
        app.playlists.playlists.first(),
        app.history.recent.first(),
        app.queue.load(),
    )

    private suspend fun usedCollection(): Uri {
        val tree = app.collection("Album/01.mp3", "Album/02.mp3", name = "old")
        app.library.toggleFavorite("Album/01.mp3")
        app.playlists.create("Mix", listOf("Album/02.mp3", "Album/01.mp3"))
        val generation = app.queue.load().generation
        val state = PlaybackState(currentRowId = 7, positionMs = 90, listenId = 3)
        assertTrue(app.queue.save(generation, listOf(QueueRow(7, "Album/01.mp3", 0)), state))
        assertTrue(app.history.recordPlay(generation, "Album/01.mp3", 50, state.copy(counted = true)))
        return tree
    }

    private fun otherFolder(): Uri = app.documents.root("new").also {
        app.documents.file(it, "Album/03.mp3")
        app.documents.file(it, "Album/01.mp3")
    }

    private fun permissions() = app.context.contentResolver.persistedUriPermissions.map { it.uri }

    @Test
    fun `the same collection keeps everything and matches by path`() = test {
        val old = usedCollection()
        val before = data()
        val new = otherFolder()
        assertTrue(app.folder.isOtherFolder(new))
        assertFalse(app.folder.isOtherFolder(old))
        val moved = app.documents.nodes.values.last { it.name == "01.mp3" }

        app.choose(new, NewFolder.SAME_COLLECTION)

        val after = data()
        assertEquals(new, after.folder)
        assertEquals(before.playlists, after.playlists)
        assertEquals(before.plays, after.plays)
        val generation = app.queue.load().generation
        assertEquals((before.queue as SavedQueue).copy(generation = generation), after.queue)
        assertEquals(listOf("Album/01.mp3", "Album/03.mp3"), after.songs.map { it.path })
        assertEquals(before.songs.first(), after.songs.first())
        assertTrue(app.library.documentUris(listOf("Album/01.mp3")).values.single().toString().endsWith(moved.id))
        assertEquals(listOf(new), permissions())
        val grant = app.context.contentResolver.persistedUriPermissions.single()
        assertTrue(grant.isReadPermission && !grant.isWritePermission)
    }

    @Test
    fun `songs can be played from the new place before its scan has listed them`() = test {
        usedCollection()
        val new = otherFolder()
        val moved = app.documents.nodes.values.last { it.name == "01.mp3" }
        val release = CountDownLatch(1)
        var listings = 0
        app.documents.onQueryChildren = { if (it.name == "new" && ++listings == 2) release.awaitOrFail() }

        assertEquals(null, app.folder.choose(new, NewFolder.SAME_COLLECTION))
        val uri = app.library.documentUris(listOf("Album/01.mp3")).values.single()
        release.countDown()
        assertTrue(uri.toString().endsWith(moved.id))
    }

    @Test
    fun `a different collection keeps nothing and stops playback first`() = test {
        usedCollection()
        val before = data()
        val new = otherFolder()
        var atStop: Data? = null
        app.stopPlayback = { atStop = data() }

        app.choose(new, NewFolder.DIFFERENT_COLLECTION)

        assertEquals(before, atStop)
        val after = data()
        assertEquals(new, after.folder)
        assertEquals(listOf("Album/01.mp3", "Album/03.mp3"), after.songs.map { it.path })
        assertTrue(after.songs.none { it.favorite || it.plays > 0 || it.lastPlayedAt > 0 })
        assertEquals(emptyList<Any>(), after.playlists)
        assertEquals(emptyList<Any>(), after.plays)
        assertEquals(SavedQueue(app.queue.load().generation, emptyList(), PlaybackState()), after.queue)
        assertEquals(listOf(new), permissions())
    }

    @Test
    fun `an unreadable or empty folder changes nothing`() = test {
        val old = usedCollection()
        val before = data()
        val new = otherFolder()
        app.stopPlayback = { error("must not stop") }

        app.documents.onQueryChildren = { if (it.name == "Album") throw IllegalStateException() }
        for (collection in NewFolder.entries) {
            assertEquals(FolderError.QUERY_FAILED, app.folder.choose(new, collection))
        }
        app.documents.onQueryChildren = {}
        val empty = app.documents.root("empty")
        for (collection in NewFolder.entries) {
            assertEquals(FolderError.NO_SONGS, app.folder.choose(empty, collection))
        }

        assertEquals(before, data())
        assertEquals(listOf(old), permissions())
    }

    @Test
    fun `an empty folder is allowed while the library is empty`() = test {
        app.choose(app.documents.root("first"))
        for (collection in NewFolder.entries) {
            val next = app.documents.root(collection.name)
            app.choose(next, collection)
            assertEquals(next, app.folder.folder.first())
        }
    }

    @Test
    fun `an empty folder is refused when a scan saves a song meanwhile`() = test {
        val first = app.documents.root("first")
        app.choose(first)
        val song = LibraryRow("1.mp3", "doc", "1", "", "", null, null, null)
        app.stopPlayback = { app.database.library().put(song) }
        assertEquals(
            FolderError.NO_SONGS,
            app.folder.choose(app.documents.root("empty"), NewFolder.DIFFERENT_COLLECTION),
        )
        assertEquals(listOf(song), app.database.library().all())
        assertEquals(first, app.folder.folder.first())
        assertEquals(listOf(first), permissions())
    }

    @Test
    fun `an old document ID is never combined with the new folder`() = test {
        val old = app.collection("same.mp3", "old-only.mp3", name = "old")
        app.library.toggleFavorite("old-only.mp3")
        val state = PlaybackState(listenId = 1, counted = true)
        assertTrue(app.history.recordPlay(app.queue.load().generation, "old-only.mp3", 50, state))
        val new = app.documents.root("new")
        app.documents.file(new, "same.mp3")
        // In the new folder, the ID of the old file belongs to another file.
        val id = app.documents.find("old-only.mp3").id
        app.documents.nodes[id] =
            FakeDocuments.Node(id, "other.mp3", app.documents.rootNode(new), "audio/mpeg", 10, 1_000)
        val release = CountDownLatch(1)
        var listings = 0
        app.documents.onQueryChildren = { if (it.name == "new" && ++listings == 2) release.awaitOrFail() }

        assertEquals(null, app.folder.choose(new, NewFolder.SAME_COLLECTION))
        val uris = app.library.documentUris(listOf("old-only.mp3"))
        release.countDown()
        assertEquals(emptyMap<String, Uri>(), uris)
        app.scanner.latest!!.await()

        app.documents.file(new, "old-only.mp3")
        app.scan()
        val song = app.library.songs.first().single { it.path == "old-only.mp3" }
        assertEquals(Triple(true, 1, 50L), Triple(song.favorite, song.plays, song.lastPlayedAt))
    }

    @Test
    fun `cancelling during the last query changes nothing`() = test {
        val old = usedCollection()
        val before = data()
        val new = app.documents.root("flat")
        app.documents.file(new, "1.mp3")
        var stopped = false
        app.stopPlayback = { stopped = true }
        val last = CountDownLatch(1)
        val release = CountDownLatch(1)
        var queries = 0
        // The root is queried before and after the listing.
        app.documents.onQueryDocument = {
            if (++queries == 2) {
                last.countDown()
                release.awaitOrFail()
            }
        }
        val choice = async(Dispatchers.IO) {
            app.folder.choose(new, NewFolder.DIFFERENT_COLLECTION)
        }
        last.awaitOrFail()
        choice.cancel()
        release.countDown()
        choice.cancelAndJoin()

        assertFalse(stopped)
        assertEquals(before, data())
        assertEquals(listOf(old), permissions())
    }

    @Test
    fun `a failed second choice of the current folder keeps its permission`() = test {
        val old = usedCollection()
        app.documents.onQueryDocument = { throw IllegalStateException() }
        assertEquals(FolderError.QUERY_FAILED, app.folder.choose(old, NewFolder.SAME_COLLECTION))
        assertEquals(listOf(old), permissions())
    }

    @Test
    fun `nothing is cleared when playback cannot be stopped`() = test {
        val old = usedCollection()
        val before = data()
        app.stopPlayback = { error("still playing") }
        val new = otherFolder()
        assertThrows(IllegalStateException::class.java) {
            test { app.folder.choose(new, NewFolder.DIFFERENT_COLLECTION) }
        }
        assertEquals(before, data())
        assertEquals(listOf(old), permissions())
    }

    @Test
    fun `cancelling while the new folder is read changes nothing`() = test {
        val old = usedCollection()
        val before = data()
        val new = otherFolder()
        val listing = CountDownLatch(1)
        val release = CountDownLatch(1)
        app.documents.onQueryChildren = {
            listing.countDown()
            release.awaitOrFail()
        }
        val choice = async(Dispatchers.IO) {
            app.folder.choose(new, NewFolder.DIFFERENT_COLLECTION)
        }
        listing.awaitOrFail()
        choice.cancel()
        release.countDown()
        choice.cancelAndJoin()
        assertEquals(before, data())
        assertEquals(listOf(old), permissions())
    }

    @Test
    fun `a scan of the old folder never writes into the new collection`() = test {
        val old = usedCollection()
        app.documents.file(old, "Album/old-only.mp3")
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        app.documents.onOpen = {
            if (it.name == "old-only.mp3") {
                reading.countDown()
                release.awaitOrFail()
            }
        }
        // A second scanner, so that only the check in the database can stop it, not the restart.
        val late = app.newScanner().start()
        reading.awaitOrFail()

        app.choose(otherFolder(), NewFolder.DIFFERENT_COLLECTION)
        release.countDown()

        assertEquals(ScanResult.Superseded, late.await())
        assertEquals(listOf("Album/01.mp3", "Album/03.mp3"), app.paths())
    }

    @Test
    fun `a listing of the old folder never removes songs of the new collection`() = test {
        usedCollection()
        val listing = CountDownLatch(1)
        val release = CountDownLatch(1)
        app.documents.onQueryChildren = {
            if (it.name == "old") {
                listing.countDown()
                release.awaitOrFail()
            }
        }
        val late = app.newScanner().start()
        listing.awaitOrFail()
        app.choose(otherFolder(), NewFolder.DIFFERENT_COLLECTION)
        release.countDown()

        assertEquals(ScanResult.Superseded, late.await())
        assertEquals(listOf("Album/01.mp3", "Album/03.mp3"), app.paths())
    }
}
