package io.github.firstp1ck.quickshellmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.flowWithLifecycle
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.data.RepeatMode
import io.github.firstp1ck.quickshellmusic.library.fallbackTitle
import io.github.firstp1ck.quickshellmusic.playback.PlaybackClient

/** How much room the player bar may take from the list. */
internal enum class BarSize {
    FULL,

    /** The seek bar below a row with everything else. */
    TWO_ROWS,

    /** One row with everything, for landscape. */
    ONE_ROW,

    /** One row with the main buttons, for example while the keyboard is open. */
    SMALL,
}

@Composable
internal fun PlayerBar(
    now: NowPlaying,
    player: PlaybackClient,
    onToggleFavorite: (path: String) -> Unit,
    size: BarSize,
) = Column(Modifier.fillMaxWidth()) {
    MenuLine()
    if (size == BarSize.FULL) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SongTitle(now, Modifier.weight(1f))
            Favorite(now, onToggleFavorite)
        }
        SeekBar(now, player)
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Shuffle(now, player)
            MainButtons(now, player)
            Repeat(now, player)
        }
        return@Column
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        SongTitle(now, Modifier.weight(1f))
        if (size == BarSize.SMALL) {
            MainButtons(now, player)
        } else {
            Favorite(now, onToggleFavorite)
            if (size == BarSize.ONE_ROW) {
                SeekBar(now, player, Modifier.weight(1f))
            }
            Shuffle(now, player)
            MainButtons(now, player)
            Repeat(now, player)
        }
    }
    if (size == BarSize.TWO_ROWS) SeekBar(now, player)
}

@Composable
private fun SongTitle(now: NowPlaying, modifier: Modifier) = Column(
    modifier.semantics(mergeDescendants = true) {}.padding(start = 8.dp),
) {
    val title = now.path?.let { now.song?.title ?: fallbackTitle(it) }
    Line(title ?: stringResource(R.string.nothing_queued), style = Type.title.copy(fontSize = Type.body.fontSize))
    val details = now.song?.let { song -> song.artist.ifEmpty { song.album } }.orEmpty()
    // Kept while empty, so the bar does not change its height between songs.
    Line(details, style = Type.small)
}

@Composable
private fun Favorite(now: NowPlaying, onToggle: (path: String) -> Unit) = FavoriteToggle(
    on = now.song?.favorite == true,
    label = stringResource(R.string.favorite),
    onToggle = { now.song?.let { onToggle(it.path) } },
    enabled = now.song != null,
)

@Composable
private fun Shuffle(now: NowPlaying, player: PlaybackClient) = IconToggle(
    R.drawable.ic_shuffle,
    stringResource(R.string.shuffle),
    now.shuffle,
    { player.setShuffle(!now.shuffle) },
)

@Composable
private fun MainButtons(now: NowPlaying, player: PlaybackClient) {
    val enabled = now.path != null
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconAction(R.drawable.ic_previous, stringResource(R.string.previous), player::previous, enabled = enabled)
        if (now.playing) {
            IconAction(R.drawable.ic_pause, stringResource(R.string.pause), player::pause, selected = true)
        } else {
            IconAction(R.drawable.ic_play, stringResource(R.string.play), player::play, enabled = enabled, selected = true)
        }
        IconAction(R.drawable.ic_next, stringResource(R.string.next), player::next, enabled = enabled)
    }
}

@Composable
private fun Repeat(now: NowPlaying, player: PlaybackClient) {
    val (state, next) = when (now.repeat) {
        RepeatMode.OFF -> R.string.repeat_off to RepeatMode.ALL
        RepeatMode.ALL -> R.string.repeat_all to RepeatMode.ONE
        RepeatMode.ONE -> R.string.repeat_one to RepeatMode.OFF
    }
    IconAction(
        if (now.repeat == RepeatMode.ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
        stringResource(R.string.repeat),
        { player.setRepeat(next) },
        selected = now.repeat != RepeatMode.OFF,
        state = stringResource(state),
    )
}

/** Collects the position itself, so that its ticks draw nothing else again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(now: NowPlaying, player: PlaybackClient, modifier: Modifier = Modifier) {
    val enabled = now.path != null
    val length = now.durationMs?.takeIf { it > 0 && enabled }
    var position by remember { mutableLongStateOf(0) }
    // A drag belongs to the row it began on. A new row therefore gets a new slider, which the finger does not move.
    val drag = remember(now.rowId, length) { Drag(SliderState(trackRange = 0f..(length ?: 1).toFloat())) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(player, lifecycle, drag) {
        player.positionMs.flowWithLifecycle(lifecycle).collect {
            position = it
            if (!drag.dragging) drag.target = null
        }
    }
    val shown = if (enabled) drag.target?.toLong() ?: position else 0
    drag.slider.value = if (length == null) 0f else shown.toFloat().coerceIn(0f, length.toFloat())
    val label = stringResource(R.string.position)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Line(clock(shown), style = Type.small.copy(color = Palette.ink))
        key(drag) {
            Slider(
                drag.slider,
                onValueChange = {
                    drag.dragging = true
                    drag.target = it
                },
                Modifier.weight(1f).semantics { contentDescription = label },
                enabled = length != null,
                onValueChangeFinished = {
                    drag.dragging = false
                    // The bar follows the player with a delay, so the player is asked which row it is on.
                    if (player.state.value?.currentRowId == now.rowId) drag.target?.let { player.seekTo(it.toLong()) }
                },
                thumb = {
                    Box(Modifier.size(14.dp).background(if (length == null) Palette.disabled else Palette.primary, CircleShape))
                },
                track = { slider ->
                    val played = if (length == null) 0f else slider.value / length
                    Box(Modifier.fillMaxWidth().height(4.dp).background(Palette.line, CircleShape)) {
                        Box(Modifier.fillMaxWidth(played).fillMaxHeight().background(Palette.primary, CircleShape))
                    }
                },
            )
        }
        // The library's length, as the lists show it. The player's can be a millisecond short of a full second.
        val text = (now.song?.durationMs ?: now.durationMs)?.let(::clock) ?: "–:––"
        Line(text, style = Type.small.copy(color = Palette.ink))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private class Drag(val slider: SliderState) {
    // Where the finger is, or where it was until the player has moved there.
    var target by mutableStateOf<Float?>(null)
    var dragging by mutableStateOf(false)
}
