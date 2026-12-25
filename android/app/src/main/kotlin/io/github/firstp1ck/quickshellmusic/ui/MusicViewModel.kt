package io.github.firstp1ck.quickshellmusic.ui

import android.database.SQLException
import android.net.Uri
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.firstp1ck.quickshellmusic.MusicApp
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.library.ScanResult
import io.github.firstp1ck.quickshellmusic.library.ScanState
import io.github.firstp1ck.quickshellmusic.library.Song
import io.github.firstp1ck.quickshellmusic.library.SongSort
import io.github.firstp1ck.quickshellmusic.library.fallbackTitle
import io.github.firstp1ck.quickshellmusic.library.search
import io.github.firstp1ck.quickshellmusic.playback.PlaybackClient
import io.github.firstp1ck.quickshellmusic.playback.PlayerEvent
import io.github.firstp1ck.quickshellmusic.playlists.PlaylistResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Tab { LIBRARY, QUEUE, PLAYLISTS, FAVORITES, RECENT }

sealed interface Setup {
    data object Loading : Setup

    data object NoFolder : Setup

    data object Ready : Setup
}

/** @property total how many songs there are without the search */
data class Browse(val songs: List<Song>, val total: Int, val query: String, val sort: SongSort)

/** @property song null when it is missing from the library */
data class SongRow(val key: Long, val target: SongTarget, val song: Song?, val isCurrent: Boolean)

/** @property total how many rows are queued, with those already played */
data class QueueView(val rows: List<SongRow>, val total: Int)

sealed interface PlaylistItem {
    data class Header(val id: Long, val name: String, val songs: Int, val isOpen: Boolean) : PlaylistItem

    data class Entry(val row: SongRow) : PlaylistItem
}

/** @property openId the expanded playlist, if it still exists */
data class PlaylistsView(val items: List<PlaylistItem>, val count: Int, val openId: Long?)

/** @property hasSong whether the playlist already contains the song to add */
data class PlaylistChoice(val id: Long, val name: String, val hasSong: Boolean)

/** @property song null when it is missing from the library */
data class MenuSong(val path: String, val song: Song?)

/**
 * Everything the player bar shows except the position, which changes too often for it.
 *
 * @property path null when nothing is queued
 * @property rowId the current queue row, which tells a song apart from the same song after it
 * @property durationMs the player's length, which seeking uses
 */
data class NowPlaying(
    val path: String? = null,
    val song: Song? = null,
    val playing: Boolean = false,
    val rowId: Long? = null,
    val durationMs: Long? = null,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
)

/**
 * @property news what just worked, shown for a few seconds and before [error]
 * @property error stays until the user closes it, a newer one replaces it or the user starts over
 */
data class Notices(val news: String? = null, val error: String? = null)

/** The state of the one screen. It survives rotation, and what [saved] holds also a restart by Android. */
class MusicViewModel(private val app: MusicApp, private val saved: SavedStateHandle) : ViewModel() {
    private val work = app.collection
    private val mutableOverlay = MutableStateFlow(saved.get<Bundle>(OVERLAY)?.let(::overlayOf))
    private val mutableNotices = MutableStateFlow(Notices())
    private val mutableNameError = MutableStateFlow<Int?>(null)
    private val scanErrorSeen = MutableStateFlow(false)
    private val openPlaylist = saved.getStateFlow<Long?>(OPEN_PLAYLIST, null)
    private val sortName = saved.getStateFlow(SORT, SongSort.NEWEST.name)

    /** The open playlist as the user saw it when the menu opened. Too long to survive a restart. */
    private var seenPlaylist = emptyList<String>()

    val player = PlaybackClient(app)

    private val songs = app.library.songs.shareIn(viewModelScope, WHILE_VISIBLE, replay = 1)
    private val byPath = songs.map { all -> all.associateBy { it.path } }
        .flowOn(Dispatchers.Default)
        .shareIn(viewModelScope, WHILE_VISIBLE, replay = 1)
    private val currentPath = player.state.map { it?.current?.path }.distinctUntilChanged()

    val setup: StateFlow<Setup> = app.folder.folder
        .map { if (it == null) Setup.NoFolder else Setup.Ready }
        .state(Setup.Loading)
    val tab: StateFlow<Tab> = saved.getStateFlow(TAB, Tab.LIBRARY.name)
        .map(::tabOf)
        .stateIn(viewModelScope, SharingStarted.Eagerly, tabOf(saved[TAB]))
    val sort: StateFlow<SongSort> = sortName.map(::sortOf).state(sortOf(sortName.value))
    val overlay: StateFlow<Overlay?> = mutableOverlay.asStateFlow()
    val collection: StateFlow<CollectionState> = work.state
    val notices: StateFlow<Notices> = mutableNotices.asStateFlow()

    /** Why the queue was not saved, while its name is still being asked for. */
    @get:StringRes
    val nameError: StateFlow<Int?> = mutableNameError.asStateFlow()

    /** Idle once the user has closed an error. */
    val scan: StateFlow<ScanState> = combine(app.scanner.state, scanErrorSeen) { state, seen ->
        if (seen && state is ScanResult.Failed) ScanState.Idle else state
    }.state(ScanState.Idle)

    val search = TextFieldState(saved[QUERY] ?: "")

    val library: StateFlow<Browse?> = browse { true }
    val favorites: StateFlow<Browse?> = browse { it.favorite }

    val queue: StateFlow<QueueView?> = combine(
        player.state.filterNotNull().map { Triple(it.upcoming, it.currentRowId, it.queue.size) }.distinctUntilChanged(),
        byPath,
    ) { (rows, currentId, total), found ->
        val shown = rows.map {
            SongRow(it.id, SongTarget(Place.QUEUE, it.path, rowId = it.id), found[it.path], it.id == currentId)
        }
        QueueView(shown, total)
    }.flowOn(Dispatchers.Default).state(null)

    val playlists: StateFlow<PlaylistsView?> = combine(
        app.playlists.playlists,
        byPath,
        openPlaylist,
        currentPath,
    ) { all, found, openId, current ->
        val open = all.find { it.id == openId }
        val items = all.flatMap { list ->
            val header = PlaylistItem.Header(list.id, list.name, list.paths.size, list === open)
            if (list !== open) return@flatMap listOf(header)
            listOf(header) + list.paths.mapIndexed { position, path ->
                val target = SongTarget(Place.PLAYLIST, path, playlistId = list.id, position = position)
                PlaylistItem.Entry(SongRow(position.toLong(), target, found[path], path == current))
            }
        }
        PlaylistsView(items, all.size, open?.id)
    }.flowOn(Dispatchers.Default).state(null)

    val recent: StateFlow<List<SongRow>?> = combine(app.history.recent, byPath, currentPath) { plays, found, current ->
        plays.mapIndexed { index, play ->
            // Older entries of the same song are earlier listens.
            val isCurrent = index == 0 && play.path == current
            SongRow(play.id, SongTarget(Place.RECENT, play.path), found[play.path], isCurrent)
        }
    }.flowOn(Dispatchers.Default).state(null)

    val nowPlaying: StateFlow<NowPlaying> = combine(player.state.filterNotNull(), byPath) { state, found ->
        val path = state.current?.path
        val song = path?.let(found::get)
        NowPlaying(path, song, state.playing, state.currentRowId, state.durationMs ?: song?.durationMs, state.shuffle, state.repeat)
    }.flowOn(Dispatchers.Default).state(NowPlaying())

    val menuSong: StateFlow<MenuSong?> = combine(mutableOverlay, byPath) { overlay, found ->
        (overlay as? Overlay.SongMenu)?.target?.path?.let { MenuSong(it, found[it]) }
    }.state(null)

    val choices: StateFlow<List<PlaylistChoice>?> = combine(mutableOverlay, app.playlists.playlists) { overlay, all ->
        val path = (overlay as? Overlay.ChoosePlaylist)?.path ?: return@combine null
        all.map { PlaylistChoice(it.id, it.name, path in it.paths) }
    }.flowOn(Dispatchers.Default).state(null)

    init {
        work.scanOnce()
        viewModelScope.launch { snapshotFlow { search.text.toString() }.collect { saved[QUERY] = it } }
        viewModelScope.launch { player.events.collect(::show) }
        viewModelScope.launch {
            app.scanner.state.collect { if (it !is ScanResult.Failed) scanErrorSeen.value = false }
        }
    }

    override fun onCleared() = player.disconnect()

    fun openTab(tab: Tab) {
        saved[TAB] = tab.name
        mutableNotices.update { it.copy(news = null) }
    }

    fun sortBy(sort: SongSort) {
        saved[SORT] = sort.name
    }

    fun togglePlaylist(id: Long) {
        saved[OPEN_PLAYLIST] = id.takeIf { it != openPlaylist.value }
    }

    fun open(overlay: Overlay) {
        if (overlay is Overlay.SongMenu) {
            val entries = playlists.value?.items.orEmpty().filterIsInstance<PlaylistItem.Entry>()
            seenPlaylist = entries.map { it.row.target.path }
        }
        mutableNameError.value = null
        mutableOverlay.value = overlay
        saved[OVERLAY] = overlay.toBundle()
    }

    fun closeOverlay() {
        mutableOverlay.value = null
        saved.remove<Bundle>(OVERLAY)
    }

    /** Plays a tapped row. */
    fun play(target: SongTarget) = when (target.place) {
        Place.LIBRARY, Place.RECENT -> player.addAndPlay(target.path)
        Place.QUEUE -> player.jumpTo(target.rowId)
        Place.PLAYLIST -> player.playPlaylistFrom(target.playlistId, target.position, target.path)
    }

    fun playNext(target: SongTarget) {
        if (target.place == Place.QUEUE) player.moveNext(target.rowId) else player.playNext(target.path)
        inform(R.string.plays_next)
    }

    fun addToQueue(path: String) {
        player.add(path)
        inform(R.string.added_to_queue)
    }

    fun toggleFavorite(path: String) = edit {
        if (!app.library.toggleFavorite(path)) complain(R.string.song_not_in_library)
    }

    /** Takes the song out of the queue or playlist it was shown in. */
    fun remove(target: SongTarget) {
        if (target.place == Place.QUEUE) {
            player.remove(target.rowId)
            return
        }
        val seen = seenPlaylist
        edit { report(app.playlists.remove(target.playlistId, target.position, target.path, seen)) }
    }

    fun addToPlaylist(choice: PlaylistChoice, path: String) = edit {
        val result = app.playlists.add(choice.id, path)
        report(result)
        if (result == PlaylistResult.DONE) inform(R.string.added_to_playlist, choice.name)
    }

    /** Closes the question only when the queue was saved. */
    fun saveQueue(name: String) = edit {
        val generation = app.folder.generation()
        // Not the player's queue, which can still be the one of an old collection.
        val paths = app.playbackWriter.load().rows.map { it.path }
        val trimmed = name.trim()
        val result = app.playlists.create(trimmed, paths, generation)
        mutableNameError.value = result.message
        if (result == PlaylistResult.DONE) {
            closeOverlay()
            inform(R.string.queue_saved, trimmed)
        }
    }

    fun deletePlaylist(id: Long) = edit { report(app.playlists.delete(id)) }

    fun refresh() {
        startOver()
        app.scanner.start()
    }

    fun importPlaylists() {
        startOver()
        work.importPlaylists()
    }

    fun closeImport() = work.forgetImport()

    fun declineImport() = work.forgetOffer()

    /** Continues after the folder picker. Asks only if the answer matters. */
    fun choose(tree: Uri) {
        viewModelScope.launch {
            if (app.folder.isOtherFolder(tree)) {
                open(Overlay.SameCollection(tree))
            } else {
                startOver()
                work.change(tree, NewFolder.SAME_COLLECTION)
            }
        }
    }

    fun change(tree: Uri, collection: NewFolder) {
        closeOverlay()
        startOver()
        work.change(tree, collection)
    }

    fun noFolderPicker() = complain(R.string.error_no_picker)

    fun closeNews() = mutableNotices.update { it.copy(news = null) }

    fun closeError() = mutableNotices.update { it.copy(error = null) }

    fun closeChangeError() = work.forgetError()

    fun closeScanError() {
        scanErrorSeen.value = true
    }

    private fun browse(wanted: (Song) -> Boolean): StateFlow<Browse?> =
        combine(songs, saved.getStateFlow(QUERY, ""), sortName) { all, text, sort -> Triple(all, text, sortOf(sort)) }
            .conflate()
            .map { (all, text, sort) ->
                val shown = all.filter(wanted)
                Browse(shown.search(text, sort), shown.size, text.trim(), sort)
            }
            .flowOn(Dispatchers.Default)
            .state(null)

    private suspend fun show(event: PlayerEvent) {
        when (event) {
            is PlayerEvent.SongFailed ->
                complain(R.string.song_failed, byPath.first()[event.path]?.title ?: fallbackTitle(event.path))
            is PlayerEvent.SongsSkipped -> {
                val text = app.resources.getQuantityString(R.plurals.songs_skipped, event.count, event.count)
                mutableNotices.value = Notices(error = text)
            }
            PlayerEvent.NothingToPlay -> complain(R.string.nothing_to_play)
        }
    }

    private fun report(result: PlaylistResult) {
        result.message?.let { complain(it) }
    }

    private fun inform(@StringRes text: Int, vararg values: Any) {
        mutableNotices.update { it.copy(news = app.getString(text, *values)) }
    }

    private fun complain(@StringRes text: Int, vararg values: Any) {
        mutableNotices.value = Notices(error = app.getString(text, *values))
    }

    /** What the user starts now would be hidden by an old message. */
    private fun startOver() {
        mutableNotices.value = Notices()
    }

    private fun edit(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (_: SQLException) {
                complain(R.string.error_save_failed)
            }
        }
    }

    private fun <T> Flow<T>.state(initial: T): StateFlow<T> = stateIn(viewModelScope, WHILE_VISIBLE, initial)

    private companion object {
        const val TAB = "tab"
        const val QUERY = "query"
        const val SORT = "sort"
        const val OPEN_PLAYLIST = "open-playlist"
        const val OVERLAY = "overlay"

        /** Long enough for a rotation. */
        val WHILE_VISIBLE = SharingStarted.WhileSubscribed(5_000)

        fun tabOf(name: String?): Tab = Tab.entries.find { it.name == name } ?: Tab.LIBRARY

        fun sortOf(name: String?): SongSort = SongSort.entries.find { it.name == name } ?: SongSort.NEWEST
    }
}
