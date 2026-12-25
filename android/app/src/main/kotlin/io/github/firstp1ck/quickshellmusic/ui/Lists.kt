package io.github.firstp1ck.quickshellmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.library.SongSort

/** Above this text size the name of the sorting would leave no room for the search text. */
private const val LARGE_TEXT = 1.3f

@Composable
internal fun SearchRow(search: TextFieldState, label: String, sort: SongSort, onSort: (SongSort) -> Unit) {
    val focus = LocalFocusManager.current
    var sorting by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Entry(
            search,
            label,
            Modifier.weight(1f),
            options = KeyboardOptions(imeAction = ImeAction.Search),
            // The results are already there.
            onDone = { focus.clearFocus() },
        ) {
            if (search.text.isNotEmpty()) {
                IconAction(R.drawable.ic_close, stringResource(R.string.clear_search), search::clearText)
            }
        }
        Box {
            val name = stringResource(R.string.sort_songs)
            val current = stringResource(sort.label)
            if (LocalDensity.current.fontScale > LARGE_TEXT) {
                IconAction(R.drawable.ic_sort, name, { sorting = true }, state = current, tint = Palette.primary)
            } else {
                Row(
                    Modifier
                        .heightIn(min = Touch)
                        .clip(Corner)
                        .clickable(onClickLabel = name, role = Role.DropdownList) { sorting = true }
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_sort), name, Modifier.size(18.dp), Palette.primary)
                    Line(current, style = Type.label.copy(color = Palette.primary, fontWeight = FontWeight.Medium))
                }
            }
            AnchoredMenu(sorting, { sorting = false }) {
                for (option in SongSort.entries) {
                    MenuEntry(
                        stringResource(option.label),
                        {
                            sorting = false
                            onSort(option)
                        },
                        selected = option == sort,
                    )
                }
            }
        }
    }
}

/** @param empty the text for a list without songs, given whether a search hides them */
@Composable
internal fun SongList(browse: Browse, actions: SongActions, empty: @Composable (searched: Boolean) -> String) {
    val list = rememberLazyListState()
    // Results of another search start at the top. New songs, stars and a rotation leave the list where it is.
    var shown by rememberSaveable { mutableStateOf(browse.query + "\n" + browse.sort) }
    LaunchedEffect(browse.query, browse.sort) {
        val wanted = browse.query + "\n" + browse.sort
        if (shown != wanted) list.scrollToItem(0)
        shown = wanted
    }
    if (browse.songs.isEmpty()) {
        EmptyText(empty(browse.total > 0))
        return
    }
    val showPlays = browse.sort == SongSort.MOST_PLAYED
    LazyColumn(Modifier.fillMaxSize(), list) {
        items(browse.songs, contentType = { 0 }) { song ->
            val target = remember(song.path) { SongTarget(Place.LIBRARY, song.path) }
            SongItem(target, song, actions, showPlays = showPlays)
        }
    }
}

/** The queue and Last played, whose rows can repeat a song. */
@Composable
internal fun RowList(rows: List<SongRow>, actions: SongActions, empty: String) {
    val list = rememberLazyListState()
    StayAtTop(list, rows)
    if (rows.isEmpty()) {
        EmptyText(empty)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), list) {
        items(rows, key = { it.key }) { SongItem(it.target, it.song, actions, it.isCurrent) }
    }
}

/**
 * Keeps showing the start of a list that shows it now. By default the list would follow its first
 * row, which hides a new entry above it, and jumps to the end when repeat-all moves the row there.
 */
@Composable
private fun StayAtTop(list: LazyListState, rows: List<SongRow>) {
    val previous = remember { arrayOf(rows) }
    SideEffect {
        if (previous[0] !== rows && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) {
            list.requestScrollToItem(0)
        }
        previous[0] = rows
    }
}

internal class PlaylistActions(
    val toggle: (id: Long) -> Unit,
    val play: (id: Long) -> Unit,
    val shuffle: (id: Long) -> Unit,
    val delete: (id: Long, name: String) -> Unit,
)

@Composable
internal fun PlaylistList(view: PlaylistsView, actions: PlaylistActions, songActions: SongActions) {
    val list = rememberLazyListState()
    var shown by rememberSaveable { mutableStateOf(view.openId) }
    LaunchedEffect(view.openId) {
        // Closing the previous playlist can move this one out of sight.
        if (view.openId != null && view.openId != shown) {
            list.scrollToItem(view.items.indexOfFirst { it is PlaylistItem.Header && it.isOpen })
        }
        shown = view.openId
    }
    if (view.items.isEmpty()) {
        EmptyText(stringResource(R.string.empty_playlists))
        return
    }
    LazyColumn(Modifier.fillMaxSize(), list) {
        itemsIndexed(
            view.items,
            // Only one playlist is open, so the position names an entry.
            key = { _, item -> if (item is PlaylistItem.Header) "list ${item.id}" else "song ${(item as PlaylistItem.Entry).row.key}" },
            contentType = { _, item -> item is PlaylistItem.Header },
        ) { _, item ->
            when (item) {
                is PlaylistItem.Header -> PlaylistHeader(item, actions)
                is PlaylistItem.Entry -> with(item.row) {
                    SongItem(target, song, songActions, isCurrent, number = target.position + 1)
                }
            }
        }
    }
}

@Composable
private fun PlaylistHeader(list: PlaylistItem.Header, actions: PlaylistActions) = Row(
    Modifier
        .fillMaxWidth()
        .clip(Corner)
        .background(if (list.isOpen) Palette.selection else Color.Transparent),
    verticalAlignment = Alignment.CenterVertically,
) {
    val state = stringResource(if (list.isOpen) R.string.expanded else R.string.collapsed)
    Row(
        Modifier
            .weight(1f)
            .heightIn(min = 56.dp)
            .clickable(
                onClickLabel = stringResource(if (list.isOpen) R.string.collapse else R.string.expand),
                role = Role.Button,
            ) { actions.toggle(list.id) }
            .semantics { stateDescription = state }
            .padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = if (list.isOpen) R.drawable.ic_expanded else R.drawable.ic_collapsed
        val color = if (list.isOpen) Palette.primary else Palette.ink
        Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp), color)
        Column {
            Line(list.name, style = Type.body.copy(color = color, fontWeight = FontWeight.Bold))
            Line(pluralStringResource(R.plurals.songs, list.songs, list.songs), style = Type.small)
        }
    }
    val hasSongs = list.songs > 0
    if (list.isOpen) {
        IconAction(
            R.drawable.ic_delete,
            stringResource(R.string.delete_playlist, list.name),
            { actions.delete(list.id, list.name) },
            tint = Palette.muted,
        )
    }
    IconAction(
        R.drawable.ic_shuffle,
        stringResource(R.string.shuffle_playlist, list.name),
        { actions.shuffle(list.id) },
        enabled = hasSongs,
    )
    IconAction(
        R.drawable.ic_play,
        stringResource(R.string.play_playlist, list.name),
        { actions.play(list.id) },
        enabled = hasSongs,
    )
}

@Composable
internal fun EmptyText(text: String) = Box(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
    contentAlignment = Alignment.Center,
) {
    Text(text, style = Type.body, color = Palette.muted, textAlign = TextAlign.Center)
}
