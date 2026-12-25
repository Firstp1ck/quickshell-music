package io.github.firstp1ck.quickshellmusic.library

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class FolderError {
    /** No folder was chosen yet. */
    NO_FOLDER,
    PERMISSION_LOST,
    FOLDER_MISSING,
    QUERY_FAILED,

    /** Nested deeper than [MAX_DEPTH] or more than [MAX_FOLDERS] folders, most likely a loop. */
    TREE_TOO_LARGE,

    /** The folder has no songs although the library has some. */
    NO_SONGS,

    /** The database could not be written, for example because the phone is full. */
    SAVE_FAILED,
}

class FolderException(val error: FolderError, cause: Throwable? = null) : Exception(error.name, cause)

internal const val MAX_DEPTH = 64
internal const val MAX_FOLDERS = 50_000

/** A file below the music folder. [size] and [modifiedAt] are null when the provider does not know them. */
data class FolderFile(val path: String, val documentId: String, val size: Long?, val modifiedAt: Long?)

/** Both lists hold each path once. */
data class FolderListing(val songs: List<FolderFile>, val playlists: List<FolderFile>)

/** Lists a folder chosen in Android's folder picker. */
class FolderReader(private val resolver: ContentResolver) {
    /**
     * Lists every audio and playlist file, including those in folders that start with a dot.
     * Blocks while it queries the provider.
     *
     * @throws FolderException if any part could not be read, so a returned listing is always complete
     */
    suspend fun list(tree: Uri): FolderListing {
        val root = rootId(tree)
        requireRoot(tree, root)
        val songs = mutableListOf<FolderFile>()
        val playlists = mutableListOf<FolderFile>()
        val visited = mutableSetOf(root)
        val pending = ArrayDeque(listOf(Folder(root, "", 0)))
        while (pending.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val folder = pending.removeFirst()
            for (child in children(tree, folder)) {
                if (child.isFolder) {
                    if (!visited.add(child.file.documentId)) continue
                    if (folder.depth == MAX_DEPTH || visited.size > MAX_FOLDERS) {
                        throw FolderException(FolderError.TREE_TOO_LARGE)
                    }
                    pending += Folder(child.file.documentId, child.file.path + "/", folder.depth + 1)
                    continue
                }
                val name = child.file.path.substringAfterLast('/')
                // Providers often report audio as application/octet-stream, so only the name decides.
                if (isAudioName(name)) songs += child.file else if (isPlaylistName(name)) playlists += child.file
            }
        }
        // Folders on a removed SD card look empty, so the root has to be there after the walk as well.
        requireRoot(tree, root)
        return FolderListing(songs.oncePerPath(), playlists.oncePerPath())
    }

    private fun rootId(tree: Uri): String = try {
        DocumentsContract.getTreeDocumentId(tree)
    } catch (e: IllegalArgumentException) {
        throw FolderException(FolderError.QUERY_FAILED, e)
    }

    /** Android answers a query for the children of a missing folder with an empty list, not an error. */
    private fun requireRoot(tree: Uri, root: String) {
        val found = query(
            DocumentsContract.buildDocumentUriUsingTree(tree, root),
            arrayOf(Document.COLUMN_MIME_TYPE),
            FolderError.FOLDER_MISSING,
        ) { it.moveToFirst() && it.getString(0) == Document.MIME_TYPE_DIR }
        if (!found) throw FolderException(FolderError.FOLDER_MISSING)
    }

    private fun children(tree: Uri, folder: Folder): List<Child> =
        query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder.documentId),
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE,
                Document.COLUMN_LAST_MODIFIED,
            ),
            FolderError.QUERY_FAILED,
        ) { cursor ->
            if (cursor.extras.getString(DocumentsContract.EXTRA_ERROR) != null ||
                cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING)
            ) {
                throw FolderException(FolderError.QUERY_FAILED)
            }
            buildList {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1)
                    // Such a name would make the relative path ambiguous.
                    if (name.isNullOrEmpty() || name == "." || name == ".." || '/' in name) continue
                    val file = FolderFile(folder.prefix + name, cursor.getString(0), cursor.known(3), cursor.known(4))
                    add(Child(file, cursor.getString(2) == Document.MIME_TYPE_DIR))
                }
            }
        }

    // Providers throw almost any exception for a folder they cannot read.
    @Suppress("TooGenericExceptionCaught")
    private fun <T> query(uri: Uri, columns: Array<String>, whenNull: FolderError, read: (Cursor) -> T): T = try {
        val cursor = resolver.query(uri, columns, null, null) ?: throw FolderException(whenNull)
        cursor.use(read)
    } catch (e: FolderException) {
        throw e
    } catch (e: SecurityException) {
        throw FolderException(FolderError.PERMISSION_LOST, e)
    } catch (e: Exception) {
        throw FolderException(FolderError.QUERY_FAILED, e)
    }

    private fun Cursor.known(column: Int): Long? = if (isNull(column)) null else getLong(column).takeIf { it > 0 }

    /** Two documents can share a name in one folder. The lower document ID wins in every scan. */
    private fun List<FolderFile>.oncePerPath() = sortedBy { it.documentId }.distinctBy { it.path }

    private class Folder(val documentId: String, val prefix: String, val depth: Int)

    private class Child(val file: FolderFile, val isFolder: Boolean)
}
