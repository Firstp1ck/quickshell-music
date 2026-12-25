package io.github.firstp1ck.quickshellmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.library.Song
import io.github.firstp1ck.quickshellmusic.library.fallbackTitle

/** What a row can do, so that rows share one instance and are not drawn again for it. */
internal class SongActions(
    val play: (SongTarget) -> Unit,
    val openMenu: (SongTarget) -> Unit,
    val toggleFavorite: (path: String) -> Unit,
)

/**
 * One song in any list.
 *
 * @param song null when it is missing from the library
 * @param number its place in the playlist
 * @param showPlays whether the play count matters here, because there is no room for it everywhere
 */
@Composable
internal fun SongItem(
    target: SongTarget,
    song: Song?,
    actions: SongActions,
    isCurrent: Boolean = false,
    number: Int? = null,
    showPlays: Boolean = false,
) {
    val title = song?.title ?: fallbackTitle(target.path)
    // A missing song can only be taken out of the list it is in.
    val hasMenu = song != null || target.place == Place.QUEUE || target.place == Place.PLAYLIST
    val menuLabel = stringResource(R.string.open_song_menu)
    val currentLabel = stringResource(R.string.current_song)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(Corner)
            .background(if (isCurrent) Palette.selection else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .combinedClickable(
                    enabled = hasMenu,
                    onClickLabel = if (song == null) menuLabel else stringResource(R.string.play),
                    onLongClickLabel = menuLabel,
                    onLongClick = { actions.openMenu(target) },
                    onClick = { if (song == null) actions.openMenu(target) else actions.play(target) },
                )
                .semantics {
                    if (isCurrent) stateDescription = currentLabel
                    if (hasMenu) {
                        customActions = listOf(
                            CustomAccessibilityAction(menuLabel) {
                                actions.openMenu(target)
                                true
                            },
                        )
                    }
                }
                .padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val color = if (isCurrent) Palette.primary else Palette.ink
            if (number != null) {
                val style = Type.small.copy(color = if (isCurrent) color else Palette.muted, textAlign = TextAlign.End)
                Text(number.toString(), Modifier.widthIn(min = 24.dp), style = style)
            }
            Column(Modifier.weight(1f)) {
                val weight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                Line(title, style = Type.body.copy(color = color, fontWeight = weight))
                if (song == null) {
                    Line(stringResource(R.string.missing_song), style = Type.small.copy(color = Palette.warning))
                } else {
                    Details(song, showPlays)
                }
            }
        }
        if (song != null) {
            FavoriteToggle(song.favorite, stringResource(R.string.favorite_song, title), { actions.toggleFavorite(song.path) })
        }
        if (hasMenu) {
            IconAction(
                R.drawable.ic_more,
                stringResource(R.string.song_menu, title),
                { actions.openMenu(target) },
                tint = Palette.muted,
            )
        }
    }
}

@Composable
private fun Details(song: Song, showPlays: Boolean) {
    val names = artistAndAlbum(song)
    val plays = if (showPlays) pluralStringResource(R.plurals.plays, song.plays, song.plays) else null
    val ownLine = plays != null && isLargeText()
    if (ownLine && names.isNotEmpty()) Line(names, style = Type.small)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Line(if (ownLine) plays else names, Modifier.weight(1f), Type.small)
        if (plays != null && !ownLine) Line(plays, style = Type.small)
        song.durationMs?.let { Line(clock(it), style = Type.small) }
    }
}

internal fun artistAndAlbum(song: Song): String = listOf(song.artist, song.album).filter { it.isNotEmpty() }.joinToString(" / ")

/** Minutes and seconds, also above an hour, as in the desktop player. */
internal fun clock(ms: Long): String {
    val seconds = ms / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
