package io.github.firstp1ck.quickshellmusic.ui

import android.net.Uri
import android.os.Bundle

enum class Place { LIBRARY, QUEUE, PLAYLIST, RECENT }

/**
 * The row a menu or a tap belongs to.
 *
 * @property rowId the queue row, only in [Place.QUEUE]
 * @property playlistId only in [Place.PLAYLIST], like [position], which counts missing songs
 */
data class SongTarget(
    val place: Place,
    val path: String,
    val rowId: Long = 0,
    val playlistId: Long = 0,
    val position: Int = 0,
)

/** What covers the lists. At most one is open. */
sealed interface Overlay {
    data class SongMenu(val target: SongTarget) : Overlay

    data class ChoosePlaylist(val path: String) : Overlay

    data object SaveQueue : Overlay

    data class DeletePlaylist(val id: Long, val name: String) : Overlay

    /** Whether [tree] holds the same songs. */
    data class SameCollection(val tree: Uri) : Overlay

    /** The second question before everything about the old collection is deleted. */
    data class ReplaceCollection(val tree: Uri) : Overlay

    data object Licenses : Overlay
}

/**
 * Plain values with fixed names, because Android can hand them to a later version of the app.
 * Anything it cannot read, and a playlist's song menu, restores as no overlay.
 */
internal fun Overlay.toBundle(): Bundle = when (this) {
    is Overlay.SongMenu -> bundle("song") {
        putString("place", target.place.name)
        putString("path", target.path)
        putLong("row", target.rowId)
        putLong("id", target.playlistId)
        putInt("position", target.position)
    }
    is Overlay.ChoosePlaylist -> bundle("choose-playlist") { putString("path", path) }
    Overlay.SaveQueue -> bundle("save-queue")
    is Overlay.DeletePlaylist -> bundle("delete-playlist") {
        putLong("id", id)
        putString("name", name)
    }
    is Overlay.SameCollection -> bundle("same-collection") { putString("tree", tree.toString()) }
    is Overlay.ReplaceCollection -> bundle("replace-collection") { putString("tree", tree.toString()) }
    Overlay.Licenses -> bundle("licenses")
}

internal fun overlayOf(saved: Bundle): Overlay? {
    val path = saved.getString("path")
    val tree = saved.getString("tree")?.let(Uri::parse)
    return when (saved.getString(KIND)) {
        "song" -> {
            val place = Place.entries.find { it.name == saved.getString("place") }
            // The playlist as the user saw it is not saved, and without it Remove could hit another copy of the song.
            if (place == null || place == Place.PLAYLIST || path == null) return null
            val target = SongTarget(place, path, saved.getLong("row"), saved.getLong("id"), saved.getInt("position"))
            Overlay.SongMenu(target)
        }
        "choose-playlist" -> path?.let(Overlay::ChoosePlaylist)
        "save-queue" -> Overlay.SaveQueue
        "delete-playlist" -> saved.getString("name")?.let { Overlay.DeletePlaylist(saved.getLong("id"), it) }
        "same-collection" -> tree?.let(Overlay::SameCollection)
        "replace-collection" -> tree?.let(Overlay::ReplaceCollection)
        "licenses" -> Overlay.Licenses
        else -> null
    }
}

private fun bundle(kind: String, values: Bundle.() -> Unit = {}) =
    Bundle().apply {
        putString(KIND, kind)
        values()
    }

private const val KIND = "kind"
