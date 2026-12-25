package io.github.firstp1ck.quickshellmusic.library

import java.text.Collator
import java.util.Locale

/**
 * A library song with its history.
 *
 * @property artist empty when unknown
 * @property lastPlayedAt milliseconds since 1970, 0 when never played
 */
data class Song(
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long?,
    val modifiedAt: Long?,
    val plays: Int,
    val lastPlayedAt: Long,
    val favorite: Boolean,
) {
    val isPrivate: Boolean get() = isPrivatePath(path)
}

enum class SongSort { NEWEST, MOST_PLAYED, LAST_PLAYED, TITLE, FOLDER }

/**
 * Makes text comparable ignoring case, like Python's `casefold`, which the desktop app uses.
 *
 * Plain lowercase keeps `ß`, so it would neither equal `ss` nor sort like it. Uppercasing turns it
 * into `SS`. The first lowercase is for the capital `ẞ`, which uppercasing leaves as it is.
 */
private fun String.foldCase(): String = lowercase(Locale.ROOT).uppercase(Locale.ROOT).lowercase(Locale.ROOT)

/** Orders songs by folder, with private songs last. */
internal fun List<Song>.inFolderOrder(): List<Song> =
    map { Triple(it, it.isPrivate, it.path.foldCase()) }
        .sortedWith(compareBy({ it.second }, { it.third }, { it.first.path }))
        .map { it.first }

/**
 * Filters and sorts [LibraryRepository.songs] for display. Ties keep the folder order.
 *
 * @param query matched ignoring case against title, artist, album and path
 */
fun List<Song>.search(query: String, sort: SongSort): List<Song> {
    val needle = query.trim().foldCase()
    val found = if (needle.isEmpty()) this else filter {
        needle in "${it.title} ${it.artist} ${it.album} ${it.path}".foldCase()
    }
    return when (sort) {
        SongSort.NEWEST -> found.sortedByDescending { it.modifiedAt ?: 0 }
        SongSort.MOST_PLAYED -> found.sortedByDescending { it.plays }
        SongSort.LAST_PLAYED -> found.sortedByDescending { it.lastPlayedAt }
        SongSort.TITLE -> {
            val collator = Collator.getInstance()
            found.map { it to collator.getCollationKey(it.title) }.sortedBy { it.second }.map { it.first }
        }
        SongSort.FOLDER -> found
    }
}
