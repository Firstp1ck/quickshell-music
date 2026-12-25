package io.github.firstp1ck.quickshellmusic.playlists

import android.net.Uri
import io.github.firstp1ck.quickshellmusic.TestApp
import io.github.firstp1ck.quickshellmusic.awaitOrFail
import io.github.firstp1ck.quickshellmusic.library.FolderError
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch

private const val BOM = "\uFEFF"

@RunWith(RobolectricTestRunner::class)
class PlaylistImporterTest {
    @get:Rule
    val app = TestApp()
    private lateinit var importer: PlaylistImporter

    @Before
    fun setUp() {
        importer = PlaylistImporter(app.context.contentResolver, app.database, app.reader, app.playlists)
    }

    private fun file(tree: Uri, path: String, content: ByteArray) =
        app.documents.file(tree, path).also { it.content = content }

    private fun file(tree: Uri, path: String, text: String) = file(tree, path, text.toByteArray())

    private suspend fun stored() = app.playlists.playlists.first().associate { it.name to it.paths }

    /** Imports one file, which must not be skipped, and returns its songs. */
    private suspend fun importOne(path: String, text: String): List<String> {
        val tree = app.collection("a.mp3")
        file(tree, path, text)
        val result = importer.importAll() as ImportResult.Finished
        assertEquals(emptyList<SkippedPlaylist>(), result.skipped)
        return stored().getValue(result.imported.single().name)
    }

    private suspend fun assertSkipped(reason: SkipReason, content: ByteArray, path: String = "Playlists/Mix.m3u8") {
        val tree = app.collection("a.mp3")
        file(tree, path, content)
        val expected = ImportResult.Finished(emptyList(), listOf(SkippedPlaylist(path, reason)))
        assertEquals(expected, importer.importAll())
        assertEquals(emptyMap<String, List<String>>(), stored())
    }

    // The texts below are the output of save() in music.py for these songs, once per playlist folder.
    private val desktopSongs = listOf(
        "Album/01.mp3", "#1 hits/é 雪.flac", "Playlists/#intro.mp3", "Playlists/Sub/x.ogg", " lead.mp3", "Album/01.mp3",
    )

    @Test
    fun `reads playlists written by the desktop in any folder`() = test {
        val tree = app.collection(*desktopSongs.distinct().toTypedArray())
        file(
            tree, "Playlists/Default.m3u8",
            "#EXTM3U\n../Album/01.mp3\n../#1 hits/é 雪.flac\n./#intro.mp3\nSub/x.ogg\n../ lead.mp3\n../Album/01.mp3\n",
        )
        file(
            tree, "Root.m3u8",
            "#EXTM3U\nAlbum/01.mp3\n./#1 hits/é 雪.flac\nPlaylists/#intro.mp3\nPlaylists/Sub/x.ogg\n lead.mp3\nAlbum/01.mp3\n",
        )
        file(
            tree, "a/b/Deep.m3u8",
            "#EXTM3U\n../../Album/01.mp3\n../../#1 hits/é 雪.flac\n../../Playlists/#intro.mp3\n" +
                "../../Playlists/Sub/x.ogg\n../../ lead.mp3\n../../Album/01.mp3\n",
        )
        val names = listOf("Default", "Root", "Deep")
        assertEquals(
            ImportResult.Finished(names.map { ImportedPlaylist(it, songs = 6, missing = 0) }, emptyList()),
            importer.importAll(),
        )
        assertEquals(names.associateWith { desktopSongs }, stored())
    }

    @Test
    fun `reads a byte order mark, CRLF, comments and blank lines`() = test {
        val text = "$BOM#EXTM3U\r\n#EXTINF:20,Title\r\n../a.mp3\r\n\r\n# note\r\n../b.mp3\r../a.mp3"
        assertEquals(listOf("a.mp3", "b.mp3", "a.mp3"), importOne("Playlists/Mix.m3u8", text))
    }

    @Test
    fun `strips only one byte order mark and also before a song`() = test {
        assertEquals(listOf("a.mp3", "Playlists/$BOM#x"), importOne("Playlists/Mix.m3u8", "${BOM}../a.mp3\n$BOM#x"))
    }

    // Expected values in the next three tests come from running parse_playlist() in music.py.
    @Test
    fun `does not trim entries`() = test {
        assertEquals(
            listOf("Playlists/ ", "Playlists/ #x", "a.mp3 ", "Playlists/\t../b"),
            importOne("Playlists/Mix.m3u8", " \n #x\n../a.mp3 \n\t../b"),
        )
    }

    @Test
    fun `splits lines where Python does`() = test {
        assertEquals(
            listOf("a", "b", "c", "d", "e", "f", "g", "h", "i\u001fj").mapIndexed { i, it -> if (i == 0) it else "Playlists/$it" },
            importOne("Playlists/Mix.m3u8", "../a\u000bb\u000cc\u001cd\u001de\u001ef\u0085g\u2028h\u2029i\u001fj"),
        )
    }

    @Test
    fun `resolves dots, repeated slashes and odd names like the desktop`() = test {
        assertEquals(
            listOf(".", ".", "Playlists/x/z", "Playlists/http:/h/a.mp3", "Playlists/..\\a.mp3", "Playlists/...", "~/a"),
            importOne("Playlists/Mix.m3u8", "..\n../\n.//x/./y/../z/\nhttp://h/a.mp3\n..\\a.mp3\n...\n../~/a"),
        )
    }

    @Test
    fun `keeps order, duplicates and missing songs and counts them`() = test {
        val tree = app.collection("a.mp3", "b.mp3")
        file(tree, "Mix.m3u8", "gone.mp3\nb.mp3\na.mp3\ngone.mp3\nb.mp3\n")
        val imported = listOf(ImportedPlaylist("Mix", songs = 5, missing = 2))
        assertEquals(ImportResult.Finished(imported, emptyList()), importer.importAll())
        assertEquals(mapOf("Mix" to listOf("gone.mp3", "b.mp3", "a.mp3", "gone.mp3", "b.mp3")), stored())
    }

    @Test
    fun `rejects a file with one entry above the music folder`() = test {
        assertSkipped(SkipReason.OUTSIDE_FOLDER, "../a.mp3\n../../a.mp3\n".toByteArray())
    }

    @Test
    fun `rejects a path that leaves the folder and comes back`() = test {
        assertSkipped(SkipReason.OUTSIDE_FOLDER, "../../music/a.mp3\n".toByteArray())
    }

    @Test
    fun `rejects a file with an absolute path`() = test {
        assertSkipped(SkipReason.OUTSIDE_FOLDER, "../a.mp3\n/a.mp3\n".toByteArray())
    }

    @Test
    fun `rejects a file that is not UTF-8`() = test {
        assertSkipped(SkipReason.NOT_UTF8, "../é.mp3\n".toByteArray(Charsets.ISO_8859_1))
    }

    @Test
    fun `rejects a file without entries`() = test {
        assertSkipped(SkipReason.NO_ENTRIES, "$BOM#EXTM3U\r\n\r\n#../a.mp3\r\n".toByteArray())
    }

    @Test
    fun `rejects an invalid name`() = test {
        assertSkipped(SkipReason.INVALID_NAME, "../a.mp3\n".toByteArray(), "Playlists/.hidden.m3u8")
    }

    @Test
    fun `accepts a file at the size limit`() = test {
        val song = "a.mp3\n"
        val filler = "#".repeat(MAX_FILE_BYTES - song.length - 1) + "\n"
        assertEquals(listOf("a.mp3"), importOne("Mix.m3u8", filler + song))
    }

    @Test
    fun `rejects a file over the size limit whatever size is reported`() = test {
        assertSkipped(SkipReason.TOO_LARGE, ("a.mp3\n" + "#".repeat(MAX_FILE_BYTES)).toByteArray())
    }

    @Test
    fun `rejects more entries than any real playlist`() = test {
        assertSkipped(SkipReason.TOO_LARGE, "a\n".repeat(MAX_ENTRIES + 1).toByteArray())
    }

    @Test
    fun `rejects an entry that is too long to be a path`() = test {
        assertSkipped(SkipReason.TOO_LARGE, "a".repeat(MAX_ENTRY_LENGTH + 1).toByteArray())
    }

    @Test
    fun `an existing playlist is never overwritten`() = test {
        val tree = app.collection("a.mp3", "b.mp3")
        app.playlists.create("Mix", listOf("a.mp3"))
        file(tree, "Mix.m3u8", "b.mp3\n")
        file(tree, "New.m3u8", "b.mp3\n")
        assertEquals(
            ImportResult.Finished(
                listOf(ImportedPlaylist("New", 1, 0)),
                listOf(SkippedPlaylist("Mix.m3u8", SkipReason.NAME_TAKEN)),
            ),
            importer.importAll(),
        )
        assertEquals(mapOf("Mix" to listOf("a.mp3"), "New" to listOf("b.mp3")), stored())
    }

    @Test
    fun `the first path wins when two folders have the same name`() = test {
        val tree = app.collection("a.mp3")
        file(tree, "B/Mix.m3u8", "b.mp3\n")
        file(tree, "A/Mix.m3u8", "a.mp3\n")
        assertEquals(
            ImportResult.Finished(
                listOf(ImportedPlaylist("Mix", 1, 1)),
                listOf(SkippedPlaylist("B/Mix.m3u8", SkipReason.NAME_TAKEN)),
            ),
            importer.importAll(),
        )
        assertEquals(mapOf("Mix" to listOf("A/a.mp3")), stored())
    }

    @Test
    fun `bad files do not stop the others and nothing is logged`() = test {
        val tree = app.collection("a.mp3")
        file(tree, "1secret.m3u8", "secret.mp3\n")
        file(tree, "2secret.m3u8", byteArrayOf(-1))
        file(tree, "3secret.m3u8", "/secret.mp3")
        file(tree, "4secret.m3u8", "secret.mp3\n")
        file(tree, "5secret.m3u8", "a.mp3\n")
        app.documents.onOpen = {
            if (it.name == "1secret.m3u8") throw FileNotFoundException()
            if (it.name == "4secret.m3u8") throw IllegalStateException()
        }
        ShadowLog.clear()
        assertEquals(
            ImportResult.Finished(
                listOf(ImportedPlaylist("5secret", 1, 0)),
                listOf(
                    SkippedPlaylist("1secret.m3u8", SkipReason.UNREADABLE),
                    SkippedPlaylist("2secret.m3u8", SkipReason.NOT_UTF8),
                    SkippedPlaylist("3secret.m3u8", SkipReason.OUTSIDE_FOLDER),
                    SkippedPlaylist("4secret.m3u8", SkipReason.UNREADABLE),
                ),
            ),
            importer.importAll(),
        )
        assertEquals(setOf("5secret"), stored().keys)
        assertEquals(emptyList<Any>(), ShadowLog.getLogs().filter { "secret" in "${it.msg} ${it.throwable?.stackTraceToString()}" })
    }

    @Test
    fun `a full database ends the import with an error`() = test {
        val tree = app.collection("a.mp3")
        file(tree, "Mix.m3u8", "a.mp3\nb.mp3\n")
        app.database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER full BEFORE INSERT ON playlist_entries WHEN NEW.position = 1 " +
                "BEGIN SELECT RAISE(ABORT, 'full'); END",
        )
        assertEquals(ImportResult.Failed(FolderError.SAVE_FAILED), importer.importAll())
        assertEquals(emptyMap<String, List<String>>(), stored())
    }

    @Test
    fun `without a readable folder nothing is imported`() = test {
        assertEquals(ImportResult.Failed(FolderError.NO_FOLDER), importer.importAll())
        val tree = app.collection("a.mp3")
        assertEquals(ImportResult.Finished(emptyList(), emptyList()), importer.importAll())
        app.documents.remove(app.documents.rootNode(tree))
        assertEquals(ImportResult.Failed(FolderError.FOLDER_MISSING), importer.importAll())
    }

    /** Changes the folder while the import has [blocked] open, then lets it go on with [finish]. */
    private suspend fun CoroutineScope.changeDuring(blocked: String, collection: NewFolder, finish: () -> Unit) {
        val old = app.collection("a.mp3", name = "old")
        val new = app.documents.root("new")
        app.documents.file(new, "a.mp3")
        file(old, "1.m3u8", "a.mp3\n")
        file(old, "2.m3u8", "a.mp3\n")
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        app.documents.onOpen = {
            if (it.name == blocked) {
                reached.countDown()
                release.awaitOrFail()
                finish()
            }
        }
        val import = async(Dispatchers.IO) { importer.importAll() }
        reached.awaitOrFail()
        assertNull(app.folder.choose(new, collection))
        release.countDown()
        assertEquals(ImportResult.Superseded, import.await())
    }

    @Test
    fun `an import of the old folder writes nothing into the new collection`() = test {
        changeDuring("2.m3u8", NewFolder.DIFFERENT_COLLECTION) {}
        assertEquals(emptyMap<String, List<String>>(), stored())
    }

    @Test
    fun `losing access to the old folder is reported as a folder change`() = test {
        changeDuring("2.m3u8", NewFolder.SAME_COLLECTION) { throw SecurityException() }
        assertEquals(mapOf("1" to listOf("a.mp3")), stored())
    }
}
