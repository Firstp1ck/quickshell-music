package io.github.firstp1ck.quickshellmusic.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.library.FolderError
import io.github.firstp1ck.quickshellmusic.library.SongSort
import io.github.firstp1ck.quickshellmusic.playlists.ImportResult
import io.github.firstp1ck.quickshellmusic.playlists.PlaylistResult
import io.github.firstp1ck.quickshellmusic.playlists.SkipReason

@get:StringRes
internal val FolderError.message: Int
    get() = when (this) {
        FolderError.NO_FOLDER -> R.string.error_no_folder
        FolderError.PERMISSION_LOST -> R.string.error_permission_lost
        FolderError.FOLDER_MISSING -> R.string.error_folder_missing
        FolderError.QUERY_FAILED -> R.string.error_query_failed
        FolderError.TREE_TOO_LARGE -> R.string.error_tree_too_large
        FolderError.NO_SONGS -> R.string.error_no_songs
        FolderError.SAVE_FAILED -> R.string.error_save_failed
    }

@get:StringRes
internal val SkipReason.message: Int
    get() = when (this) {
        SkipReason.UNREADABLE -> R.string.skip_unreadable
        SkipReason.NOT_UTF8 -> R.string.skip_not_utf8
        SkipReason.INVALID_NAME -> R.string.skip_invalid_name
        SkipReason.NAME_TAKEN -> R.string.skip_name_taken
        SkipReason.OUTSIDE_FOLDER -> R.string.skip_outside_folder
        SkipReason.NO_ENTRIES -> R.string.skip_no_entries
        SkipReason.TOO_LARGE -> R.string.skip_too_large
    }

/** Null when there is nothing to explain. */
@get:StringRes
internal val PlaylistResult.message: Int?
    get() = when (this) {
        PlaylistResult.DONE -> null
        PlaylistResult.INVALID_NAME -> R.string.playlist_invalid_name
        PlaylistResult.NAME_TAKEN -> R.string.playlist_name_taken
        PlaylistResult.NO_SONGS -> R.string.playlist_no_songs
        PlaylistResult.NOT_IN_LIBRARY -> R.string.song_not_in_library
        PlaylistResult.ALREADY_IN_PLAYLIST -> R.string.playlist_already_added
        PlaylistResult.CHANGED -> R.string.playlist_changed
    }

@get:StringRes
internal val SongSort.label: Int
    get() = when (this) {
        SongSort.NEWEST -> R.string.sort_newest
        SongSort.MOST_PLAYED -> R.string.sort_most_played
        SongSort.LAST_PLAYED -> R.string.sort_last_played
        SongSort.TITLE -> R.string.sort_title
        SongSort.FOLDER -> R.string.sort_folder
    }

/** What happened, or null when the result lists playlists instead. */
internal fun Resources.importProblem(result: ImportResult): String? = when (result) {
    is ImportResult.Finished ->
        if (result.imported.isEmpty() && result.skipped.isEmpty()) getString(R.string.import_nothing_found) else null
    is ImportResult.Failed ->
        getString(if (result.error == FolderError.SAVE_FAILED) R.string.import_save_failed else result.error.message)
    ImportResult.Superseded -> getString(R.string.import_superseded)
}
