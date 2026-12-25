package io.github.firstp1ck.quickshellmusic

import android.app.Application
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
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
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.rules.ExternalResource
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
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
        // Without this, Robolectric tells descriptors apart by identity, and no test could name one in advance.
        DataSource.setFileDescriptorTransform { file, _ -> FileInputStream(file).channel.readText() }
        database = MusicDatabase.open(context)
        reader = FolderReader(context.contentResolver)
        scanner = newScanner()
        folder = FolderRepository(context.contentResolver, database, reader, scanner) { stopPlayback() }
        library = LibraryRepository(database)
        history = HistoryRepository(database)
        playlists = PlaylistRepository(database)
        queue = QueueRepository(database)
    }

    private fun FileChannel.readText(): String {
        val bytes = ByteBuffer.allocate(size().toInt())
        read(bytes, 0)
        return String(bytes.array())
    }

    override fun after() {
        scope.cancel()
        database.close()
    }

    fun newScanner() = LibraryScanner(scope, database, reader, TagReader(context))

    suspend fun scan(): ScanResult = scanner.start().await()

    /** Chooses a folder and waits for the scan that the choice started. */
    suspend fun choose(tree: Uri, collection: NewFolder = NewFolder.SAME_COLLECTION) {
        val before = scanner.latest
        assertNull(folder.choose(tree, collection))
        val started = checkNotNull(scanner.latest) { "The choice started no scan" }
        assertNotSame("The choice started no scan", before, started)
        started.await()
    }

    /** A collection with [paths], chosen and scanned. */
    suspend fun collection(vararg paths: String, name: String = "music"): Uri {
        val tree = documents.root(name)
        paths.forEach { documents.file(tree, it) }
        choose(tree)
        return tree
    }

    suspend fun paths(): List<String> = library.songs.first().map { it.path }

    fun tag(node: FakeDocuments.Node, vararg tags: Pair<Int, String>) =
        tags.forEach { (key, value) -> ShadowMediaMetadataRetriever.addMetadata(source(node), key, value) }

    fun breakTags(node: FakeDocuments.Node) =
        ShadowMediaMetadataRetriever.addException(source(node), RuntimeException("not audio"))

    private fun source(node: FakeDocuments.Node) = DataSource.toDataSource(node.content?.let(::String) ?: node.id)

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
