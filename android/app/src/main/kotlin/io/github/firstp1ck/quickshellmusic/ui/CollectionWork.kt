package io.github.firstp1ck.quickshellmusic.ui

import android.net.Uri
import io.github.firstp1ck.quickshellmusic.library.FolderError
import io.github.firstp1ck.quickshellmusic.library.FolderException
import io.github.firstp1ck.quickshellmusic.library.FolderReader
import io.github.firstp1ck.quickshellmusic.library.FolderRepository
import io.github.firstp1ck.quickshellmusic.library.LibraryScanner
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.library.ScanResult
import io.github.firstp1ck.quickshellmusic.playlists.ImportResult
import io.github.firstp1ck.quickshellmusic.playlists.PlaylistImporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * @property changeError why the last folder choice was refused, until the user has seen it
 * @property offered number of playlist files found in a new collection, 0 when there is nothing to offer
 * @property imported the last import's result, until the user has seen it
 */
data class CollectionState(
    val changing: Boolean = false,
    val changeError: FolderError? = null,
    val offered: Int = 0,
    val importing: Boolean = false,
    val imported: ImportResult? = null,
)

/**
 * Changes the folder and imports playlists.
 *
 * @param scope belongs to the app, because neither may stop halfway when the screen goes away
 */
class CollectionWork(
    private val scope: CoroutineScope,
    private val folder: FolderRepository,
    private val reader: FolderReader,
    private val scanner: LibraryScanner,
    private val importer: PlaylistImporter,
) {
    private val mutableState = MutableStateFlow(CollectionState())
    private val scanned = AtomicBoolean()

    val state: StateFlow<CollectionState> = mutableState.asStateFlow()

    /** Looks for new songs once per app start, however often the screen is created. */
    fun scanOnce() {
        if (!scanned.compareAndSet(false, true)) return
        scope.launch { if (folder.folder.first() != null) scanner.start() }
    }

    fun change(tree: Uri, collection: NewFolder) {
        if (!begin(CollectionState::changing) { it.copy(changing = true, changeError = null, offered = 0) }) return
        scope.launch {
            val isNew = collection == NewFolder.DIFFERENT_COLLECTION || folder.folder.first() == null
            val error = folder.choose(tree, collection)
            val scan = scanner.latest
            mutableState.update { it.copy(changing = false, changeError = error) }
            if (error != null || !isNew || scan == null) return@launch
            scan.join()
            if (scan.isCancelled || scan.await() !is ScanResult.Finished) return@launch
            val found = playlistsIn(tree)
            mutableState.update { it.copy(offered = found) }
        }
    }

    fun importPlaylists() {
        if (!begin(CollectionState::importing) { it.copy(importing = true, imported = null, offered = 0) }) return
        scope.launch {
            val result = importer.importAll()
            mutableState.update { it.copy(importing = false, imported = result) }
        }
    }

    fun forgetError() = mutableState.update { it.copy(changeError = null) }

    fun forgetOffer() = mutableState.update { it.copy(offered = 0) }

    fun forgetImport() = mutableState.update { it.copy(imported = null) }

    /** @return false if it is already running */
    private fun begin(running: (CollectionState) -> Boolean, start: (CollectionState) -> CollectionState): Boolean {
        while (true) {
            val old = mutableState.value
            if (running(old)) return false
            if (mutableState.compareAndSet(old, start(old))) return true
        }
    }

    // Only an offer, so a folder that cannot be read right now is no reason to bother the user.
    private suspend fun playlistsIn(tree: Uri): Int = try {
        reader.list(tree).playlists.size
    } catch (_: FolderException) {
        0
    }
}
