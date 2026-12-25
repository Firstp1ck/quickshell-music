package io.github.firstp1ck.quickshellmusic.library

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.IOException

/** Tags found in a file. Null means missing or blank. */
data class Tags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long? = null,
)

class TagReader(private val context: Context) {
    /**
     * Reads the tags of one file. Blocks.
     *
     * @return empty tags for a file Android cannot parse, or null if the file could not be opened.
     *   The second case can be temporary, so the caller has to try again later.
     */
    fun read(uri: Uri): Tags? {
        if (!canOpen(uri)) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            Tags(
                title = retriever.text(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = retriever.text(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = retriever.text(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                durationMs = retriever.text(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
            )
        } catch (_: RuntimeException) {
            Tags()
        } finally {
            try {
                retriever.release()
            } catch (_: IOException) {
                // The tags are already read, and there is nothing left to release.
            }
        }
    }

    private fun canOpen(uri: Uri): Boolean = try {
        context.contentResolver.openFileDescriptor(uri, "r")?.close() != null
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    }

    private fun MediaMetadataRetriever.text(key: Int): String? = extractMetadata(key)?.takeIf { it.isNotBlank() }
}
