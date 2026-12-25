package io.github.firstp1ck.quickshellmusic.library

import android.database.SQLException
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.withTransaction
import io.github.firstp1ck.quickshellmusic.data.LibraryRow
import io.github.firstp1ck.quickshellmusic.data.MusicDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface ScanState {
    data object Idle : ScanState

    data object Listing : ScanState

    /** [done] of [total] new or changed files are read. */
    data class Reading(val done: Int, val total: Int) : ScanState
}

sealed interface ScanResult : ScanState {
    data class Finished(val songs: Int) : ScanResult

    /** No song was removed. After [FolderError.SAVE_FAILED], some new songs can already be saved. */
    data class Failed(val error: FolderError) : ScanResult

    /** Another folder was chosen meanwhile. Nothing was written to the new collection. */
    data object Superseded : ScanResult
}

/**
 * Brings the library in line with the music folder. Only touches the library table.
 *
 * @param scope outlives the screens, because a scan must not stop when the app is rotated.
 *   Its dispatcher must allow blocking calls.
 */
class LibraryScanner(
    private val scope: CoroutineScope,
    private val database: MusicDatabase,
    private val folders: FolderReader,
    private val tags: TagReader,
) {
    private val mutableState = MutableStateFlow<ScanState>(ScanState.Idle)
    private var running: Deferred<ScanResult>? = null

    // A cancelled scan can still sit in a blocking provider call, so the next one has to wait here.
    private val scanning = Mutex()

    val state: StateFlow<ScanState> = mutableState.asStateFlow()

    /** The scan started last, finished or not. */
    internal val latest: Deferred<ScanResult>?
        @Synchronized get() = running

    /** Starts a scan, or returns the one that is already running. */
    @Synchronized
    fun start(): Deferred<ScanResult> = running?.takeIf { it.isActive } ?: launch()

    /** Cancels a running scan and starts over. Needed after a folder change. */
    @Synchronized
    fun restart(): Deferred<ScanResult> {
        running?.cancel()
        return launch()
    }

    private fun launch(): Deferred<ScanResult> = scope.async {
        scanning.withLock {
            mutableState.value = ScanState.Listing
            val result = try {
                scan()
            } catch (_: SQLException) {
                ScanResult.Failed(FolderError.SAVE_FAILED)
            }
            result.also { mutableState.value = it }
        }
    }.also { running = it }

    private suspend fun scan(): ScanResult {
        val folder = database.folder().get() ?: return ScanResult.Failed(FolderError.NO_FOLDER)
        val tree = Uri.parse(folder.treeUri)
        val listing = try {
            folders.list(tree)
        } catch (e: FolderException) {
            return ScanResult.Failed(e.error)
        }

        var known = emptyMap<String, LibraryRow>()
        val listed = write(folder.generation) {
            known = database.library().all().associateBy { it.path }
            if (listing.songs.isNotEmpty()) updateDocumentIds(database, known, listing.songs)
        }
        if (!listed) return ScanResult.Superseded
        if (listing.songs.isEmpty() && known.isNotEmpty()) return ScanResult.Failed(FolderError.NO_SONGS)

        val changed = listing.songs.filter { known[it.path]?.isCurrent(it) != true }
        changed.forEachIndexed { index, file ->
            mutableState.value = ScanState.Reading(index, changed.size)
            val row = read(tree, file, known[file.path])
            // Saved one by one, so an interrupted scan continues here instead of starting over.
            if (!write(folder.generation) { database.library().put(row) }) return ScanResult.Superseded
        }

        // Removed last, so that a scan which cannot save the new rows keeps the old ones.
        val paths = listing.songs.mapTo(HashSet()) { it.path }
        val pruned = write(folder.generation) {
            database.library().delete(known.values.filter { it.path !in paths })
        }
        if (!pruned) return ScanResult.Superseded
        return ScanResult.Finished(listing.songs.size)
    }

    /** Runs [block] only if the folder is still the one the scan started with. */
    private suspend fun write(generation: Long, block: suspend () -> Unit): Boolean = database.withTransaction {
        (database.folder().get()?.generation == generation).also { if (it) block() }
    }

    private fun read(tree: Uri, file: FolderFile, old: LibraryRow?): LibraryRow {
        val found = tags.read(DocumentsContract.buildDocumentUriUsingTree(tree, file.documentId))
        // A file that did not open keeps its old tags and an unknown size, so the next scan retries it.
        if (found == null && old != null) return old.copy(documentId = file.documentId, size = null, modifiedAt = null)
        return LibraryRow(
            path = file.path,
            documentId = file.documentId,
            title = found?.title ?: fallbackTitle(file.path),
            artist = found?.artist.orEmpty(),
            album = found?.album ?: fallbackAlbum(file.path),
            durationMs = found?.durationMs,
            size = file.size.takeIf { found != null },
            modifiedAt = file.modifiedAt.takeIf { found != null },
        )
    }

    private fun LibraryRow.isCurrent(file: FolderFile): Boolean =
        size != null && modifiedAt != null && size == file.size && modifiedAt == file.modifiedAt
}

/** The same path can get another document ID, for example when the folder is chosen through another provider. */
internal suspend fun updateDocumentIds(
    database: MusicDatabase,
    known: Map<String, LibraryRow>,
    files: List<FolderFile>,
) {
    for (file in files) {
        val row = known[file.path] ?: continue
        if (row.documentId != file.documentId) database.library().setDocumentId(file.path, file.documentId)
    }
}
