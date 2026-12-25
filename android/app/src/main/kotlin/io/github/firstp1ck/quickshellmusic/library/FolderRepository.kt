package io.github.firstp1ck.quickshellmusic.library

import android.content.ContentResolver
import android.content.Intent
import android.database.SQLException
import android.net.Uri
import androidx.room.withTransaction
import io.github.firstp1ck.quickshellmusic.data.MusicDatabase
import io.github.firstp1ck.quickshellmusic.data.MusicFolderRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class NewFolder {
    /** The same songs in another place. Everything is kept and matched by path. */
    SAME_COLLECTION,

    /** Other songs. Library, favorites, counts, Last played, playlists, queue and playback state are cleared. */
    DIFFERENT_COLLECTION,
}

/**
 * Owns the chosen music folder and Android's permission to read it.
 *
 * @param stopPlayback runs before a collection is cleared. When it returns, the player must be
 *   stopped and must not write its old queue any more. If it throws, nothing is cleared.
 */
class FolderRepository(
    private val resolver: ContentResolver,
    private val database: MusicDatabase,
    private val folders: FolderReader,
    private val scanner: LibraryScanner,
    private val stopPlayback: suspend () -> Unit,
) {
    private val choosing = Mutex()

    /** The chosen folder, or null before the first choice. */
    val folder: Flow<Uri?> = database.folder().observe().map { it?.let { row -> Uri.parse(row.treeUri) } }.distinctUntilChanged()

    /** Changes with every choice. */
    suspend fun generation(): Long = database.folder().get()?.generation ?: 0

    /** Whether to ask if [tree] holds the same collection. Not needed for the first folder or the current one. */
    suspend fun isOtherFolder(tree: Uri): Boolean =
        database.folder().get().let { it != null && it.treeUri != tree.toString() }

    /**
     * Switches to [tree] as returned by the folder picker, and starts a scan.
     *
     * A folder without songs is refused with [FolderError.NO_SONGS] while the library has songs,
     * because clearing a collection cannot be undone.
     *
     * @return null on success, otherwise why the folder cannot be used. Then nothing has changed.
     */
    suspend fun choose(tree: Uri, collection: NewFolder): FolderError? = choosing.withLock {
        withContext(Dispatchers.IO) {
            val alreadyHeld = resolver.persistedUriPermissions.any { it.uri == tree }
            var stored = false
            try {
                resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val listing = folders.list(tree)
                requireSongs(listing)
                // The queries above block, so a cancellation during the last one is still unnoticed here.
                currentCoroutineContext().ensureActive()
                if (collection == NewFolder.DIFFERENT_COLLECTION) stopPlayback()
                withContext(NonCancellable) {
                    store(tree, collection, listing)
                    stored = true
                    scanner.restart()
                    releaseAllExcept(tree)
                }
                null
            } catch (e: FolderException) {
                e.error
            } catch (_: SecurityException) {
                FolderError.PERMISSION_LOST
            } catch (_: SQLException) {
                FolderError.SAVE_FAILED
            } finally {
                if (!stored && !alreadyHeld) release(tree)
            }
        }
    }

    private suspend fun requireSongs(listing: FolderListing) {
        if (listing.songs.isEmpty() && database.library().hasSongs()) throw FolderException(FolderError.NO_SONGS)
    }

    private suspend fun store(tree: Uri, collection: NewFolder, listing: FolderListing) = database.withTransaction {
        // Again, because a scan could save its first song after the check in choose.
        requireSongs(listing)
        val old = database.folder().get()
        var collectionNumber = old?.collection ?: 0
        if (collection == NewFolder.DIFFERENT_COLLECTION) {
            collectionNumber++
            database.queue().clearState()
            database.queue().clear()
            database.playlists().clear()
            database.history().clearPlays()
            database.history().clearStats()
            database.library().clear()
        } else {
            val known = database.library().all().associateBy { it.path }
            val paths = listing.songs.mapTo(HashSet()) { it.path }
            // An old document ID combined with the new tree could open another file.
            database.library().delete(known.values.filter { it.path !in paths })
            updateDocumentIds(database, known, listing.songs)
        }
        database.folder().put(
            MusicFolderRow(
                treeUri = tree.toString(),
                generation = (old?.generation ?: 0) + 1,
                collection = collectionNumber,
            ),
        )
    }

    /** Also drops a permission left behind if the app ended between storing a folder and this call. */
    private fun releaseAllExcept(tree: Uri) =
        resolver.persistedUriPermissions.map { it.uri }.filter { it != tree }.forEach(::release)

    private fun release(tree: Uri) {
        try {
            resolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Android already took the permission back.
        }
    }
}
