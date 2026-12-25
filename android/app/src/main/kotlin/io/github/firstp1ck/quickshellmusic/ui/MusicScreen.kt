package io.github.firstp1ck.quickshellmusic.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.library.ScanResult
import io.github.firstp1ck.quickshellmusic.library.ScanState
import kotlinx.coroutines.delay

/** Below this height the list needs some of the player bar's room, for example in landscape. */
private val LOW = 480.dp

/** Below this height, as in landscape above the keyboard, only the search and its results fit. */
private val VERY_LOW = 240.dp

/** From this height the whole player bar fits even above the keyboard. */
private val TALL = 640.dp

/** From this width the tabs leave room for the heading. */
private val WIDE = 600.dp

/** The least width for a seek bar beside the buttons, at normal text size. */
private val ONE_ROW = 720.dp

/** The least width for the title beside all buttons. */
private val TWO_ROWS = 480.dp

private const val NOTICE_MS = 4_000L

@Composable
internal fun MusicUi(model: MusicViewModel, onChooseFolder: () -> Unit) = MusicTheme {
    val setup by model.setup.collectAsStateWithLifecycle()
    val overlay by model.overlay.collectAsStateWithLifecycle()
    val saved = rememberSaveableStateHolder()
    Box(Modifier.fillMaxSize().background(Palette.surface).windowInsetsPadding(WindowInsets.safeDrawing)) {
        when {
            setup == Setup.Loading -> Unit
            setup == Setup.NoFolder -> SetupScreen(model, onChooseFolder)
            overlay == Overlay.Licenses -> LicensesScreen(model::closeOverlay)
            else -> {
                saved.SaveableStateProvider("music") { MusicScreen(model, onChooseFolder) }
                Overlays(model, overlay)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MusicScreen(model: MusicViewModel, onChooseFolder: () -> Unit) {
    val tab by model.tab.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val searches = tab == Tab.LIBRARY || tab == Tab.FAVORITES
    BackHandler(enabled = searches && model.search.text.isNotEmpty()) {
        model.search.clearText()
        focus.clearFocus()
    }
    val songActions = remember(model) {
        SongActions(model::play, { model.open(Overlay.SongMenu(it)) }, { model.toggleFavorite(it) })
    }
    val lists = rememberSaveableStateHolder()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val typing = WindowInsets.isImeVisible && maxHeight < TALL
        val onlySearch = typing && maxHeight < VERY_LOW
        val wide = maxWidth >= WIDE
        val barSize = when {
            typing || maxHeight < VERY_LOW -> BarSize.SMALL
            maxHeight >= LOW || maxWidth < TWO_ROWS -> BarSize.FULL
            maxWidth >= ONE_ROW * LocalDensity.current.fontScale -> BarSize.ONE_ROW
            else -> BarSize.TWO_ROWS
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
            if (!onlySearch) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tabs(tab, model::openTab, if (wide) Modifier else Modifier.weight(1f))
                    if (wide) ViewHeading(model, tab, Modifier.weight(1f).padding(horizontal = 12.dp))
                    MoreMenu(model, onChooseFolder)
                }
            }
            if (!wide && !typing) ViewHeading(model, tab, Modifier.fillMaxWidth().padding(horizontal = 8.dp))
            if (searches) {
                val sort by model.sort.collectAsStateWithLifecycle()
                val label = if (tab == Tab.FAVORITES) R.string.search_favorites else R.string.search_library
                SearchRow(model.search, stringResource(label), sort, model::sortBy)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                lists.SaveableStateProvider(tab.name) { TabContent(model, tab, songActions) }
            }
            Status(model, onChooseFolder)
            if (!onlySearch) {
                val now by model.nowPlaying.collectAsStateWithLifecycle()
                PlayerBar(now, model.player, { model.toggleFavorite(it) }, barSize)
            }
        }
    }
}

private val Tab.look: Pair<Int, Int>
    get() = when (this) {
        Tab.LIBRARY -> R.drawable.ic_library to R.string.library
        Tab.QUEUE -> R.drawable.ic_queue to R.string.queue
        Tab.PLAYLISTS -> R.drawable.ic_playlists to R.string.playlists
        Tab.FAVORITES -> R.drawable.ic_star to R.string.favorites
        Tab.RECENT -> R.drawable.ic_history to R.string.last_played
    }

@Composable
private fun Tabs(current: Tab, onOpen: (Tab) -> Unit, modifier: Modifier) = Row(modifier.selectableGroup()) {
    for (tab in Tab.entries) TabButton(tab.look.first, tab.look.second, tab == current, { onOpen(tab) })
}

@Composable
private fun TabButton(@DrawableRes icon: Int, @StringRes name: Int, selected: Boolean, onClick: () -> Unit) {
    val label = stringResource(name)
    Box(
        Modifier
            .size(width = 52.dp, height = Touch)
            .padding(vertical = 4.dp, horizontal = 2.dp)
            .clip(Corner)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .background(if (selected) Palette.selection else Color.Transparent)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(22.dp), if (selected) Palette.primary else Palette.ink)
    }
}

/** Names the view, because the tabs are icons only. */
@Composable
private fun ViewHeading(model: MusicViewModel, tab: Tab, modifier: Modifier) {
    if (tab == Tab.PLAYLISTS) {
        // With large text, the hint moves below the name.
        FlowRow(modifier.heightIn(min = 28.dp), Arrangement.spacedBy(10.dp), Arrangement.Center) {
            HeadingText(tab)
            Text(stringResource(R.string.playlists_hint), style = Type.small)
        }
    } else {
        CountHeading(model, tab, modifier)
    }
}

@Composable
private fun HeadingText(tab: Tab) =
    Text(stringResource(tab.look.second), Modifier.semantics { heading() }, style = Type.label, color = Palette.primary)

@Composable
private fun CountHeading(model: MusicViewModel, tab: Tab, modifier: Modifier) = Row(
    modifier.heightIn(min = if (tab == Tab.QUEUE) Touch else 28.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val songs = @Composable { count: Int? ->
        // With large text, the count moves below the name.
        FlowRow(
            Modifier.weight(1f),
            Arrangement.spacedBy(10.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            HeadingText(tab)
            Line(count?.let { pluralStringResource(R.plurals.songs, it, it) }.orEmpty(), style = Type.small)
        }
    }
    when (tab) {
        Tab.LIBRARY -> songs(model.library.collectAsStateWithLifecycle().value?.songs?.size)
        Tab.FAVORITES -> songs(model.favorites.collectAsStateWithLifecycle().value?.songs?.size)
        Tab.RECENT -> songs(model.recent.collectAsStateWithLifecycle().value?.size)
        Tab.PLAYLISTS -> Unit
        Tab.QUEUE -> {
            val queue by model.queue.collectAsStateWithLifecycle()
            val collection by model.collection.collectAsStateWithLifecycle()
            songs(queue?.rows?.size)
            TextAction(
                stringResource(R.string.save_queue),
                { model.open(Overlay.SaveQueue) },
                // A new collection clears the queue, so there may be nothing left to save.
                enabled = (queue?.total ?: 0) > 0 && !collection.changing,
                prominent = true,
            )
        }
    }
}

@Composable
private fun TabContent(model: MusicViewModel, tab: Tab, songActions: SongActions) {
    when (tab) {
        Tab.LIBRARY -> {
            val browse by model.library.collectAsStateWithLifecycle()
            val scan by model.scan.collectAsStateWithLifecycle()
            browse?.let {
                SongList(it, songActions) { searched ->
                    val scanning = scan is ScanState.Listing || scan is ScanState.Reading
                    val text = if (searched) R.string.empty_search else if (scanning) R.string.empty_library_scanning else R.string.empty_library
                    stringResource(text)
                }
            }
        }
        Tab.FAVORITES -> {
            val browse by model.favorites.collectAsStateWithLifecycle()
            browse?.let {
                SongList(it, songActions) { searched ->
                    stringResource(if (searched) R.string.empty_favorites_search else R.string.empty_favorites)
                }
            }
        }
        Tab.QUEUE -> {
            val queue by model.queue.collectAsStateWithLifecycle()
            queue?.let { RowList(it.rows, songActions, stringResource(R.string.empty_queue)) }
        }
        Tab.RECENT -> {
            val recent by model.recent.collectAsStateWithLifecycle()
            recent?.let { RowList(it, songActions, stringResource(R.string.empty_recent)) }
        }
        Tab.PLAYLISTS -> {
            val playlists by model.playlists.collectAsStateWithLifecycle()
            val actions = remember(model) {
                PlaylistActions(
                    toggle = model::togglePlaylist,
                    play = { model.player.playPlaylist(it) },
                    shuffle = model.player::shufflePlaylist,
                    delete = { id, name -> model.open(Overlay.DeletePlaylist(id, name)) },
                )
            }
            playlists?.let { PlaylistList(it, actions, songActions) }
        }
    }
}

@Composable
private fun MoreMenu(model: MusicViewModel, onChooseFolder: () -> Unit) = Box {
    var open by rememberSaveable { mutableStateOf(false) }
    val scan by model.scan.collectAsStateWithLifecycle()
    val collection by model.collection.collectAsStateWithLifecycle()
    IconAction(R.drawable.ic_more, stringResource(R.string.more), { open = true })
    AnchoredMenu(open, { open = false }) {
        val entry = @Composable { text: Int, enabled: Boolean, action: () -> Unit ->
            MenuEntry(
                stringResource(text),
                {
                    open = false
                    action()
                },
                enabled,
            )
        }
        entry(R.string.refresh_library, scan !is ScanState.Listing && scan !is ScanState.Reading, model::refresh)
        entry(R.string.change_folder, !collection.changing, onChooseFolder)
        entry(R.string.import_playlists, !collection.importing, model::importPlaylists)
        MenuLine()
        entry(R.string.licenses, true) { model.open(Overlay.Licenses) }
    }
}

/** What the app is doing, or what went wrong. The most important one, because the list needs the room. */
@Composable
private fun Status(model: MusicViewModel, onChooseFolder: () -> Unit) {
    val notices by model.notices.collectAsStateWithLifecycle()
    val collection by model.collection.collectAsStateWithLifecycle()
    val scan by model.scan.collectAsStateWithLifecycle()
    val news = notices.news
    val error = notices.error
    val shownScan = scan
    val changeError = collection.changeError
    when {
        news != null -> {
            Problem(news, model::closeNews, isError = false)
            val accessibility = LocalAccessibilityManager.current
            LaunchedEffect(news) {
                val time = accessibility?.calculateRecommendedTimeoutMillis(NOTICE_MS, containsText = true)
                delay(time ?: NOTICE_MS)
                model.closeNews()
            }
        }
        collection.changing -> Progress(stringResource(R.string.checking_folder), null)
        changeError != null -> {
            val text = stringResource(R.string.folder_not_changed) + " " + stringResource(changeError.message)
            Problem(text, model::closeChangeError) {
                TextAction(stringResource(R.string.choose_folder), onChooseFolder, prominent = true)
            }
        }
        shownScan is ScanResult.Failed -> Problem(stringResource(shownScan.error.message), model::closeScanError) {
            TextAction(stringResource(R.string.try_again), model::refresh)
            TextAction(stringResource(R.string.choose_folder), onChooseFolder, prominent = true)
        }
        error != null -> Problem(error, model::closeError)
        shownScan is ScanState.Listing -> Progress(stringResource(R.string.looking_for_songs), null)
        shownScan is ScanState.Reading -> Progress(
            stringResource(R.string.reading_songs, shownScan.done, shownScan.total),
            shownScan.done.toFloat() / shownScan.total,
        )
        collection.importing -> Progress(stringResource(R.string.importing_playlists), null)
    }
}

/** @param done from 0 to 1, or null when unknown */
@Composable
internal fun Progress(text: String, done: Float?) = Column(
    Modifier.fillMaxWidth().padding(8.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    Text(text, style = Type.small)
    if (done == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.primary, trackColor = Palette.line)
    } else {
        LinearProgressIndicator({ done }, Modifier.fillMaxWidth(), color = Palette.primary, trackColor = Palette.line)
    }
}

@Composable
internal fun Problem(
    text: String,
    onClose: () -> Unit,
    isError: Boolean = true,
    actions: (@Composable () -> Unit)? = null,
) = Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
        Text(
            text,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = Type.small,
            color = if (isError) Palette.warning else Palette.primary,
        )
        if (actions != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }
    IconAction(R.drawable.ic_close, stringResource(R.string.close), onClose, tint = Palette.muted)
}
