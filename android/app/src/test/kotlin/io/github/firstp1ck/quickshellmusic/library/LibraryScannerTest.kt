package io.github.firstp1ck.quickshellmusic.library

import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import io.github.firstp1ck.quickshellmusic.TestApp
import io.github.firstp1ck.quickshellmusic.data.PlaybackState
import io.github.firstp1ck.quickshellmusic.playback.QueueRow
import io.github.firstp1ck.quickshellmusic.awaitOrFail
import io.github.firstp1ck.quickshellmusic.test
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class LibraryScannerTest {
    @get:Rule
    val app = TestApp()

    private suspend fun assertKept(error: FolderError, vararg paths: String) {
        assertEquals(ScanResult.Failed(error), app.scan())
        assertEquals(paths.toList(), app.paths())
    }

    @Test
    fun `finds audio in dot folders by name and falls back to file and folder names`() = test {
        val tree = app.documents.root("music")
        app.documents.file(tree, "Artist/Album/01.FLAC")
        app.documents.file(tree, ".hidden/.NSFW/a.b.opus")
        app.documents.file(tree, "root.mp3")
        app.documents.file(tree, "Album/cover.jpg")
        app.documents.file(tree, ".mp3")
        app.documents.file(tree, "Lists/mix.m3u8")
        app.choose(tree)

        val found = app.library.songs.first().map { listOf(it.path, it.title, it.artist, it.album) }
        assertEquals(
            listOf(
                listOf("Artist/Album/01.FLAC", "01", "", "Album"),
                listOf("root.mp3", "root", "", ""),
                listOf(".hidden/.NSFW/a.b.opus", "a.b", "", ".NSFW"),
            ),
            found,
        )
        assertEquals(listOf("Lists/mix.m3u8"), app.reader.list(tree).playlists.map { it.path })
    }

    @Test
    fun `reads tags and treats blank ones as missing`() = test {
        val tree = app.documents.root("music")
        val tagged = app.documents.file(tree, "Folder/1.mp3")
        val blank = app.documents.file(tree, "Folder/2.mp3")
        val tags = arrayOf(TestApp.ARTIST to "Artist", TestApp.ALBUM to "Album", TestApp.DURATION to "61000")
        app.tag(tagged, TestApp.TITLE to "Title", *tags)
        app.tag(blank, TestApp.TITLE to "  ", TestApp.ALBUM to "")
        app.choose(tree)

        val (first, second) = app.library.songs.first()
        assertEquals(listOf("Title", "Artist", "Album", 61_000L), first.run { listOf(title, artist, album, durationMs) })
        assertEquals(listOf("2", "", "Folder", null), second.run { listOf(title, artist, album, durationMs) })
    }

    @Test
    fun `an unreadable file does not stop the scan and is not read again`() = test {
        val tree = app.documents.root("music")
        app.breakTags(app.documents.file(tree, "1.wma"))
        app.documents.file(tree, "2.mp3")
        app.choose(tree)
        assertEquals(listOf("1.wma", "2.mp3"), app.paths())

        app.scan()
        assertEquals(listOf("1.wma", "2.mp3"), app.documents.opened)
    }

    @Test
    fun `a file that does not open keeps its tags and is tried again`() = test {
        val tree = app.documents.root("music")
        val node = app.documents.file(tree, "1.mp3")
        app.tag(node, TestApp.TITLE to "Title")
        app.choose(tree)

        node.size = 11
        app.documents.onOpen = { throw FileNotFoundException() }
        app.scan()
        assertEquals("Title", app.library.songs.first().single().title)

        app.documents.onOpen = {}
        app.tag(node, TestApp.TITLE to "New title")
        app.scan()
        assertEquals("New title", app.library.songs.first().single().title)
    }

    @Test
    fun `reads only changed files and files with unknown size or time`() = test {
        val tree = app.documents.root("music")
        app.documents.file(tree, "same.mp3")
        val size = app.documents.file(tree, "size.mp3")
        val time = app.documents.file(tree, "time.mp3")
        app.documents.file(tree, "no-size.mp3", size = null)
        app.documents.file(tree, "zero-size.mp3", size = 0)
        app.documents.file(tree, "no-time.mp3", modifiedAt = null)
        app.documents.file(tree, "zero-time.mp3", modifiedAt = 0)
        app.documents.file(tree, "negative-time.mp3", modifiedAt = -1)
        app.choose(tree)
        assertEquals(8, app.documents.opened.size)

        app.documents.opened.clear()
        size.size = 11
        time.modifiedAt = 1_001
        app.scan()
        assertEquals(
            setOf(
                "size.mp3", "time.mp3", "no-size.mp3", "zero-size.mp3",
                "no-time.mp3", "zero-time.mp3", "negative-time.mp3",
            ),
            app.documents.opened.toSet(),
        )
    }

    @Test
    fun `an interrupted scan continues without reading again`() = test {
        val tree = app.documents.root("music")
        listOf("1.mp3", "2.mp3", "3.mp3").forEach { app.documents.file(tree, it) }
        val third = CountDownLatch(1)
        val release = CountDownLatch(1)
        app.documents.onOpen = {
            if (it.name == "3.mp3") {
                third.countDown()
                release.awaitOrFail()
            }
        }
        app.folder.choose(tree, NewFolder.SAME_COLLECTION)
        third.awaitOrFail()
        assertEquals(ScanState.Reading(2, 3), app.scanner.state.value)
        assertEquals(listOf("1.mp3", "2.mp3"), app.paths())

        val next = app.scanner.restart()
        release.countDown()
        assertEquals(ScanResult.Finished(3), next.await())
        assertEquals(listOf("1.mp3", "2.mp3", "3.mp3", "3.mp3"), app.documents.opened)
        assertEquals(ScanResult.Finished(3), app.scanner.state.value)
    }

    @Test
    fun `only one scan runs at a time`() = test {
        val tree = app.collection("1.mp3")
        app.documents.file(tree, "2.mp3")
        val release = CountDownLatch(1)
        app.documents.onOpen = { release.awaitOrFail() }
        val first = app.scanner.start()
        assertSame(first, app.scanner.start())
        release.countDown()
        assertEquals(ScanResult.Finished(2), first.await())
    }

    @Test
    fun `removes vanished songs after a complete listing`() = test {
        app.collection("a/1.mp3", "b/2.mp3")
        app.documents.remove(app.documents.find("b"))
        assertEquals(ScanResult.Finished(1), app.scan())
        assertEquals(listOf("a/1.mp3"), app.paths())
    }

    @Test
    fun `an error in any folder keeps the library`() = test {
        app.collection("a/1.mp3", "b/2.mp3")
        app.documents.remove(app.documents.find("1.mp3"))
        app.documents.onQueryChildren = { if (it.name == "b") throw IllegalStateException() }
        assertKept(FolderError.QUERY_FAILED, "a/1.mp3", "b/2.mp3")

        app.documents.onQueryChildren = { if (it.name == "b") throw SecurityException() }
        assertKept(FolderError.PERMISSION_LOST, "a/1.mp3", "b/2.mp3")

        app.documents.onQueryChildren = {}
        app.documents.childExtras = Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, "offline") }
        assertKept(FolderError.QUERY_FAILED, "a/1.mp3", "b/2.mp3")

        app.documents.childExtras = Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
        assertKept(FolderError.QUERY_FAILED, "a/1.mp3", "b/2.mp3")
    }

    @Test
    fun `every kind of unreadable root keeps the library`() = test {
        val tree = app.collection("1.mp3")
        app.documents.onQueryDocument = { throw SecurityException() }
        assertKept(FolderError.PERMISSION_LOST, "1.mp3")
        app.documents.onQueryDocument = { throw IllegalArgumentException() }
        assertKept(FolderError.QUERY_FAILED, "1.mp3")

        app.documents.onQueryDocument = {}
        app.documents.remove(app.documents.rootNode(tree))
        assertKept(FolderError.FOLDER_MISSING, "1.mp3")
        app.documents.nullForMissingRoot = false
        assertKept(FolderError.FOLDER_MISSING, "1.mp3")
    }

    @Test
    fun `a card removed during the listing keeps the library`() = test {
        val tree = app.collection("1.mp3", "b/2.mp3")
        app.documents.onQueryChildren = { if (it.name == "b") app.documents.remove(app.documents.rootNode(tree)) }
        assertKept(FolderError.FOLDER_MISSING, "1.mp3", "b/2.mp3")
    }

    @Test
    fun `an empty folder keeps the library but is fine on a first scan`() = test {
        val tree = app.documents.root("music")
        app.choose(tree)
        assertEquals(ScanResult.Finished(0), app.scanner.state.value)

        app.documents.file(tree, "1.mp3")
        app.scan()
        app.documents.remove(app.documents.find("1.mp3"))
        assertKept(FolderError.NO_SONGS, "1.mp3")
    }

    @Test
    fun `without a folder a scan fails`() = test { assertKept(FolderError.NO_FOLDER) }

    @Test
    fun `endless nesting ends in an error`() = test {
        app.collection("1.mp3")
        app.documents.onQueryChildren = { app.documents.add(it, "loop", Document.MIME_TYPE_DIR) }
        assertKept(FolderError.TREE_TOO_LARGE, "1.mp3")
    }

    @Test
    fun `ignores names that would break the path and picks one of two equal names`() = test {
        val tree = app.documents.root("music")
        val root = app.documents.rootNode(tree)
        for (name in listOf(null, "", ".", "..", "a/b")) app.documents.add(root, name, Document.MIME_TYPE_DIR)
        for (parent in app.documents.nodes.values.filter { it.parent != null }) {
            app.documents.add(parent, "inside.mp3", "audio/mpeg")
        }
        app.documents.add(root, "x/y.mp3", "audio/mpeg")
        app.documents.file(tree, "same.mp3")
        app.documents.file(tree, "same.mp3")
        app.choose(tree)
        assertEquals(listOf("same.mp3"), app.paths())
        app.documents.opened.clear()
        app.scan()
        assertEquals(emptyList<String>(), app.documents.opened)
    }

    @Test
    fun `scans leave history, playlists and queue alone`() = test {
        app.collection("1.mp3", "2.mp3")
        app.library.toggleFavorite("1.mp3")
        app.playlists.create("Mix", listOf("1.mp3", "2.mp3"))
        val collection = app.queue.load().collection
        val state = PlaybackState(currentRowId = 1, positionMs = 5, listenId = 1, counted = true)
        assertTrue(app.queue.save(collection, listOf(QueueRow(1, "1.mp3", 0)), state.copy(counted = false)))
        assertTrue(app.history.recordPlay(collection, "1.mp3", 50, state))
        val queue = app.queue.load()
        val playlists = app.playlists.playlists.first()
        val plays = app.history.recent.first()

        val node = app.documents.find("1.mp3")
        app.documents.remove(node)
        app.scan()
        assertEquals(listOf("2.mp3"), app.paths())
        assertEquals(queue, app.queue.load())
        assertEquals(playlists, app.playlists.playlists.first())
        assertEquals(plays, app.history.recent.first())

        app.documents.nodes[node.id] = node
        app.scan()
        val song = app.library.songs.first().first()
        assertEquals("1.mp3" to true, song.path to song.favorite)
        assertEquals(1 to 50L, song.plays to song.lastPlayedAt)
        assertEquals(queue, app.queue.load())
    }

    private fun sql(statement: String) = app.database.openHelper.writableDatabase.execSQL(statement)

    @Test
    fun `a rename whose new row cannot be saved keeps the old one`() = test {
        val tree = app.collection("old.mp3")
        app.documents.remove(app.documents.find("old.mp3"))
        app.documents.add(app.documents.rootNode(tree), "new.mp3", "audio/mpeg", 10, 1_000)
        sql("CREATE TRIGGER full BEFORE INSERT ON library BEGIN SELECT RAISE(ABORT, 'full'); END")

        assertKept(FolderError.SAVE_FAILED, "old.mp3")
    }

    @Test
    fun `a scan superseded before it removes vanished songs removes nothing`() = test {
        val tree = app.collection("1.mp3", "2.mp3")
        app.documents.remove(app.documents.find("1.mp3"))
        app.documents.file(tree, "3.mp3")
        // The folder is chosen anew right after the last new row is saved.
        sql("CREATE TRIGGER moved AFTER INSERT ON library BEGIN UPDATE music_folder SET generation = generation + 1; END")

        assertEquals(ScanResult.Superseded, app.scan())
        assertEquals(listOf("1.mp3", "2.mp3", "3.mp3"), app.paths())
    }

    @Test
    fun `two restarts during a blocked provider call never overlap scans`() = test {
        app.collection("1.mp3")
        val blocked = CountDownLatch(1)
        val overlapped = CountDownLatch(1)
        val release = CountDownLatch(1)
        val queries = AtomicInteger()
        app.documents.onQueryDocument = {
            if (queries.incrementAndGet() == 1) {
                blocked.countDown()
                release.awaitOrFail()
            } else if (release.count > 0) {
                overlapped.countDown()
            }
        }
        app.scanner.start()
        blocked.awaitOrFail()
        app.scanner.restart()
        val last = app.scanner.restart()

        assertFalse("A second scan ran", overlapped.await(1, TimeUnit.SECONDS))
        release.countDown()
        assertEquals(ScanResult.Finished(1), last.await())
        assertEquals(ScanResult.Finished(1), app.scanner.state.value)
    }

    @Test
    fun `tags come from the one descriptor that opened`() = test {
        val tree = app.documents.root("music")
        app.tag(app.documents.file(tree, "1.mp3"), TestApp.TITLE to "Title")
        var opens = 0
        app.documents.onOpen = { if (++opens > 1) throw FileNotFoundException() }
        app.choose(tree)

        assertEquals("Title", app.library.songs.first().single().title)
        assertEquals(listOf("1.mp3"), app.documents.opened)
    }
}
