package io.github.firstp1ck.quickshellmusic

import android.app.Application
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import io.github.firstp1ck.quickshellmusic.data.MusicDatabase
import io.github.firstp1ck.quickshellmusic.library.FolderReader
import io.github.firstp1ck.quickshellmusic.library.FolderRepository
import io.github.firstp1ck.quickshellmusic.library.LibraryRepository
import io.github.firstp1ck.quickshellmusic.library.LibraryScanner
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.library.ScanResult
import io.github.firstp1ck.quickshellmusic.library.TagReader
import io.github.firstp1ck.quickshellmusic.playback.HistoryRepository
import io.github.firstp1ck.quickshellmusic.playback.QueueRepository
import io.github.firstp1ck.quickshellmusic.playlists.PlaylistRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNull
import org.junit.rules.ExternalResource
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The app's parts on a real database file and an in-memory folder. */
class TestApp : ExternalResource() {
    val context: Context get() = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var documents: FakeDocuments
    lateinit var database: MusicDatabase
    lateinit var reader: FolderReader
    lateinit var scanner: LibraryScanner
    lateinit var folder: FolderRepository
    lateinit var library: LibraryRepository
    lateinit var history: HistoryRepository
    lateinit var playlists: PlaylistRepository
    lateinit var queue: QueueRepository
    var stopPlayback: suspend () -> Unit = {}

    override fun before() {
        documents = FakeDocuments.install()
        database = MusicDatabase.open(context)
        reader = FolderReader(context.contentResolver)
        scanner = newScanner()
        folder = FolderRepository(context.contentResolver, database, reader, scanner) { stopPlayback() }
        library = LibraryRepository(database)
        history = HistoryRepository(database)
        playlists = PlaylistRepository(database)
        queue = QueueRepository(database)
    }

    override fun after() {
        scope.cancel()
        database.close()
    }

    fun newScanner() = LibraryScanner(scope, database, reader, TagReader(context))

    suspend fun scan(): ScanResult = scanner.start().await()

    /** Chooses a folder and waits for the scan that follows. */
    suspend fun choose(tree: Uri, collection: NewFolder = NewFolder.SAME_COLLECTION) {
        assertNull(folder.choose(tree, collection))
        scan()
    }

    /** A collection with [paths], chosen and scanned. */
    suspend fun collection(vararg paths: String, name: String = "music"): Uri {
        val tree = documents.root(name)
        paths.forEach { documents.file(tree, it) }
        choose(tree)
        return tree
    }

    suspend fun paths(): List<String> = library.songs.first().map { it.path }

    fun tag(tree: Uri, node: FakeDocuments.Node, vararg tags: Pair<Int, String>) =
        tags.forEach { (key, value) -> ShadowMediaMetadataRetriever.addMetadata(source(tree, node), key, value) }

    fun breakTags(tree: Uri, node: FakeDocuments.Node) =
        ShadowMediaMetadataRetriever.addException(source(tree, node), RuntimeException("not audio"))

    private fun source(tree: Uri, node: FakeDocuments.Node) =
        DataSource.toDataSource(context, DocumentsContract.buildDocumentUriUsingTree(tree, node.id))

    companion object {
        const val TITLE = MediaMetadataRetriever.METADATA_KEY_TITLE
        const val ARTIST = MediaMetadataRetriever.METADATA_KEY_ARTIST
        const val ALBUM = MediaMetadataRetriever.METADATA_KEY_ALBUM
        const val DURATION = MediaMetadataRetriever.METADATA_KEY_DURATION
    }
}

fun test(block: suspend CoroutineScope.() -> Unit) = read(block)

fun <T> read(block: suspend CoroutineScope.() -> T): T = runBlocking { withTimeout(30_000, block) }

fun CountDownLatch.awaitOrFail() = check(await(10, TimeUnit.SECONDS)) { "Nothing happened within 10 seconds" }
