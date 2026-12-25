package io.github.firstp1ck.quickshellmusic.playlists

import android.content.ContentResolver
import android.database.SQLException
import android.net.Uri
import android.provider.DocumentsContract
import io.github.firstp1ck.quickshellmusic.data.MusicDatabase
import io.github.firstp1ck.quickshellmusic.data.MusicFolderRow
import io.github.firstp1ck.quickshellmusic.library.FolderError
import io.github.firstp1ck.quickshellmusic.library.FolderException
import io.github.firstp1ck.quickshellmusic.library.FolderFile
import io.github.firstp1ck.quickshellmusic.library.FolderReader
import io.github.firstp1ck.quickshellmusic.playback.isCurrent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** @property missing how many of the [songs] entries name a file that is not in the music folder */
data class ImportedPlaylist(val name: String, val songs: Int, val missing: Int)

/** @property path relative to the music folder, because two skipped files can share a name */
data class SkippedPlaylist(val path: String, val reason: SkipReason)

sealed interface ImportResult {
    /** Every file is in one of the lists, in path order. Both are empty if the folder has no playlist files. */
    data class Finished(val imported: List<ImportedPlaylist>, val skipped: List<SkippedPlaylist>) : ImportResult

    /** With [FolderError.SAVE_FAILED], some playlists can already be imported. Otherwise none is. */
    data class Failed(val error: FolderError) : ImportResult

    /**
     * Another folder was chosen meanwhile. Nothing was written after that. Playlists imported before
     * are kept if it holds the same collection.
     */
    data object Superseded : ImportResult
}

/** Copies the `.m3u8` files of the music folder into the app. Existing playlists are never changed. */
class PlaylistImporter(
    private val resolver: ContentResolver,
    private val database: MusicDatabase,
    private val folders: FolderReader,
    private val playlists: PlaylistRepository,
) {
    /** Cancelling stops between two files and keeps the playlists imported so far. */
    suspend fun importAll(): ImportResult = withContext(Dispatchers.IO) {
        try {
            val folder = database.folder().get() ?: return@withContext ImportResult.Failed(FolderError.NO_FOLDER)
            val result = try {
                importFrom(folder)
            } catch (e: FolderException) {
                ImportResult.Failed(e.error)
            }
            // Choosing a folder gives up access to the old one, which looks like a read error here.
            if (database.isCurrent(folder.generation)) result else ImportResult.Superseded
        } catch (_: SQLException) {
            ImportResult.Failed(FolderError.SAVE_FAILED)
        }
    }

    private suspend fun importFrom(folder: MusicFolderRow): ImportResult {
        val tree = Uri.parse(folder.treeUri)
        val listing = folders.list(tree)
        // The listing is complete even while the first scan is still filling the library.
        val present = listing.songs.mapTo(HashSet()) { it.path }
        val imported = mutableListOf<ImportedPlaylist>()
        val skipped = mutableListOf<SkippedPlaylist>()
        // Of two files with the same name, the first path wins in every import.
        for (file in listing.playlists.sortedBy { it.path }) {
            currentCoroutineContext().ensureActive()
            val name = file.path.substringAfterLast('/').substringBeforeLast('.')
            val reason = try {
                val paths = parsePlaylist(read(tree, file), file.path.substringBeforeLast('/', ""))
                when (playlists.create(name, paths, folder.generation)) {
                    PlaylistResult.DONE -> {
                        imported += ImportedPlaylist(name, paths.size, paths.count { it !in present })
                        null
                    }
                    PlaylistResult.INVALID_NAME -> SkipReason.INVALID_NAME
                    PlaylistResult.NAME_TAKEN -> SkipReason.NAME_TAKEN
                    PlaylistResult.NO_SONGS -> SkipReason.NO_ENTRIES
                    PlaylistResult.CHANGED -> return ImportResult.Superseded
                    PlaylistResult.NOT_IN_LIBRARY, PlaylistResult.ALREADY_IN_PLAYLIST -> error("Not a result of create")
                }
            } catch (e: PlaylistFileException) {
                e.reason
            }
            if (reason != null) skipped += SkippedPlaylist(file.path, reason)
        }
        return ImportResult.Finished(imported, skipped)
    }

    // Providers throw almost any exception for a file they cannot open.
    @Suppress("TooGenericExceptionCaught")
    private fun read(tree: Uri, file: FolderFile): ByteArray = try {
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, file.documentId)
        val stream = resolver.openInputStream(uri) ?: throw PlaylistFileException(SkipReason.UNREADABLE)
        stream.use { it.readLimited() }
    } catch (e: PlaylistFileException) {
        throw e
    } catch (e: Exception) {
        throw PlaylistFileException(SkipReason.UNREADABLE, e)
    }

    /** Counts what it reads, because the size a provider reports can be missing or wrong. */
    private fun InputStream.readLimited(): ByteArray {
        val content = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = read(buffer)
            if (count < 0) return content.toByteArray()
            if (content.size() + count > MAX_FILE_BYTES) throw PlaylistFileException(SkipReason.TOO_LARGE)
            content.write(buffer, 0, count)
        }
    }
}
