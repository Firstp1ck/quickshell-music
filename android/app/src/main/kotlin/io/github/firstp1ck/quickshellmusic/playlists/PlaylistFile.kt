package io.github.firstp1ck.quickshellmusic.playlists

import java.nio.charset.CharacterCodingException

enum class SkipReason {
    UNREADABLE,
    NOT_UTF8,
    INVALID_NAME,
    NAME_TAKEN,
    OUTSIDE_FOLDER,
    NO_ENTRIES,

    /** Over [MAX_FILE_BYTES], [MAX_ENTRIES] or [MAX_ENTRY_LENGTH], so most likely not a real playlist. */
    TOO_LARGE,
}

internal class PlaylistFileException(val reason: SkipReason, cause: Throwable? = null) : Exception(reason.name, cause)

internal const val MAX_FILE_BYTES = 4 * 1024 * 1024
internal const val MAX_ENTRIES = 50_000

/**
 * Linux allows no longer path. A single line of megabytes would also exceed what Android can read
 * back from a database row, which would break the list of all playlists.
 */
internal const val MAX_ENTRY_LENGTH = 4096

/** The line ends of Python's `str.splitlines`, which the desktop player uses. */
private val LINE_ENDS =
    charArrayOf('\n', '\r', '\u000b', '\u000c', '\u001c', '\u001d', '\u001e', '\u0085', '\u2028', '\u2029')

/**
 * Reads the songs of an `.m3u8` file by the rules of `parse_playlist` in `music.py`.
 *
 * @param folder the file's folder relative to the music folder, empty for the music folder itself
 * @return paths relative to the music folder, in order and with duplicates
 * @throws PlaylistFileException if the file cannot be used
 */
internal fun parsePlaylist(content: ByteArray, folder: String): List<String> {
    val text = try {
        content.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    } catch (e: CharacterCodingException) {
        throw PlaylistFileException(SkipReason.NOT_UTF8, e)
    }
    val parents = folder.split('/').filter { it.isNotEmpty() }
    val paths = mutableListOf<String>()
    for (line in text.splitToSequence(*LINE_ENDS)) {
        if (line.isEmpty() || line.startsWith('#')) continue
        if (line.length > MAX_ENTRY_LENGTH || paths.size == MAX_ENTRIES) {
            throw PlaylistFileException(SkipReason.TOO_LARGE)
        }
        paths += resolve(parents, line) ?: throw PlaylistFileException(SkipReason.OUTSIDE_FOLDER)
    }
    return paths
}

/** Returns null for an absolute path or one that leaves the music folder. */
private fun resolve(parents: List<String>, entry: String): String? {
    if (entry.startsWith('/')) return null
    val parts = parents.toMutableList()
    for (part in entry.split('/')) {
        when (part) {
            "", "." -> Unit
            ".." -> parts.removeLastOrNull() ?: return null
            else -> parts += part
        }
    }
    // Like the desktop, an entry naming the music folder itself stays as a missing song.
    return parts.joinToString("/").ifEmpty { "." }
}
