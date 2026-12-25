package io.github.firstp1ck.quickshellmusic.library

import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.withTransaction
import io.github.firstp1ck.quickshellmusic.data.MAX_QUERY_VALUES
import io.github.firstp1ck.quickshellmusic.data.MusicDatabase
import io.github.firstp1ck.quickshellmusic.data.TrackStatsRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

class LibraryRepository(private val database: MusicDatabase) {
    /** All songs in folder order, private songs last. Use [search] to filter and sort them. */
    val songs: Flow<List<Song>> = database.library().observeSongs()
        .conflate()
        .map { it.inFolderOrder() }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    /** One song, or null while it is not in the library. */
    fun song(path: String): Flow<Song?> = database.library().observeSong(path).distinctUntilChanged()

    /** @return false if [path] is no longer in the library */
    suspend fun toggleFavorite(path: String): Boolean = database.withTransaction {
        database.library().contains(path).also { found ->
            if (found) {
                database.history().addStats(TrackStatsRow(path))
                database.history().toggleFavorite(path)
            }
        }
    }

    /** Where to play [paths] from. Paths missing from the library are left out. */
    suspend fun documentUris(paths: Collection<String>): Map<String, Uri> = database.withTransaction {
        val tree = Uri.parse(database.folder().get()?.treeUri ?: return@withTransaction emptyMap())
        paths.distinct().chunked(MAX_QUERY_VALUES).flatMap { database.library().find(it) }
            .associate { it.path to DocumentsContract.buildDocumentUriUsingTree(tree, it.documentId) }
    }
}
