package io.github.firstp1ck.quickshellmusic.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.library.Song
import io.github.firstp1ck.quickshellmusic.library.fallbackTitle
import io.github.firstp1ck.quickshellmusic.playlists.ImportResult

/** The open menu or question. News about playlists wait until it is closed. */
@Composable
internal fun Overlays(model: MusicViewModel, overlay: Overlay?) {
    val collection by model.collection.collectAsStateWithLifecycle()
    val imported = collection.imported
    when (overlay) {
        is Overlay.SongMenu -> SongMenu(model, overlay.target)
        is Overlay.ChoosePlaylist -> ChoosePlaylist(model, overlay.path)
        Overlay.SaveQueue -> SaveQueue(model)
        is Overlay.DeletePlaylist -> Question(
            stringResource(R.string.delete_playlist_title),
            stringResource(R.string.delete_playlist_text, overlay.name),
            model::closeOverlay,
        ) {
            TextAction(
                stringResource(R.string.delete),
                {
                    model.closeOverlay()
                    model.deletePlaylist(overlay.id)
                },
                Modifier.fillMaxWidth(),
                prominent = true,
            )
        }
        is Overlay.SameCollection -> Question(
            stringResource(R.string.same_collection_title),
            stringResource(R.string.same_collection_text),
            model::closeOverlay,
        ) {
            TextAction(
                stringResource(R.string.same_collection_yes),
                { model.change(overlay.tree, NewFolder.SAME_COLLECTION) },
                Modifier.fillMaxWidth(),
                prominent = true,
            )
            TextAction(
                stringResource(R.string.same_collection_no),
                { model.open(Overlay.ReplaceCollection(overlay.tree)) },
                Modifier.fillMaxWidth(),
            )
        }
        is Overlay.ReplaceCollection -> Question(
            stringResource(R.string.replace_collection_title),
            listOf(R.string.replace_collection_text, R.string.replace_collection_list, R.string.replace_collection_warning)
                .map { stringResource(it) }.joinToString("\n"),
            model::closeOverlay,
        ) {
            TextAction(
                stringResource(R.string.replace_collection_confirm),
                { model.change(overlay.tree, NewFolder.DIFFERENT_COLLECTION) },
                Modifier.fillMaxWidth(),
                prominent = true,
            )
        }
        Overlay.Licenses, null -> when {
            imported != null -> ImportSummary(imported, model::closeImport)
            collection.offered > 0 -> Question(
                stringResource(R.string.offer_title),
                pluralStringResource(R.plurals.offer_text, collection.offered, collection.offered),
                model::declineImport,
                cancel = R.string.not_now,
            ) {
                TextAction(
                    stringResource(R.string.import_action),
                    model::importPlaylists,
                    Modifier.fillMaxWidth(),
                    prominent = true,
                )
            }
        }
    }
}

@Composable
private fun Question(
    title: String,
    text: String,
    onCancel: () -> Unit,
    cancel: Int = R.string.cancel,
    answers: @Composable () -> Unit,
) = Panel(
    title,
    onCancel,
    actions = {
        answers()
        TextAction(stringResource(cancel), onCancel, Modifier.fillMaxWidth())
    },
) { Text(text, style = Type.body) }

@Composable
private fun SongMenu(model: MusicViewModel, target: SongTarget) {
    val found = model.menuSong.collectAsStateWithLifecycle().value
    // Until then a present song would look missing for a moment.
    if (found?.path != target.path) return
    val song = found.song
    val queue by model.queue.collectAsStateWithLifecycle()
    val isCurrent = target.place == Place.QUEUE && queue?.rows?.any { it.isCurrent && it.key == target.rowId } == true
    Panel(
        song?.title ?: fallbackTitle(target.path),
        model::closeOverlay,
        subtitle = song?.let { menuDetails(it) } ?: stringResource(R.string.missing_song),
        padding = 4.dp,
    ) {
        val entry = @Composable { text: Int, action: () -> Unit ->
            MenuEntry(
                stringResource(text),
                {
                    model.closeOverlay()
                    action()
                },
            )
        }
        if (song != null) {
            val inPlaylist = target.place == Place.PLAYLIST
            entry(if (inPlaylist) R.string.play_from_here else R.string.play_now) { model.play(target) }
            if (!isCurrent) entry(R.string.play_next) { model.playNext(target) }
            if (target.place != Place.QUEUE) entry(R.string.add_to_queue) { model.addToQueue(target.path) }
            MenuLine()
            entry(R.string.add_to_playlist) { model.open(Overlay.ChoosePlaylist(target.path)) }
            entry(if (song.favorite) R.string.remove_from_favorites else R.string.add_to_favorites) {
                model.toggleFavorite(target.path)
            }
        }
        val removal = when (target.place) {
            Place.QUEUE -> R.string.remove_from_queue
            Place.PLAYLIST -> R.string.remove_from_playlist
            Place.LIBRARY, Place.RECENT -> null
        }
        if (removal != null) {
            if (song != null) MenuLine()
            entry(removal) { model.remove(target) }
        }
    }
}

@Composable
private fun menuDetails(song: Song): String =
    listOf(artistAndAlbum(song), pluralStringResource(R.plurals.plays, song.plays, song.plays))
        .filter { it.isNotEmpty() }.joinToString("  ·  ")

@Composable
private fun ChoosePlaylist(model: MusicViewModel, path: String) {
    val choices by model.choices.collectAsStateWithLifecycle()
    Panel(
        stringResource(R.string.choose_playlist),
        model::closeOverlay,
        padding = 4.dp,
        actions = { TextAction(stringResource(R.string.cancel), model::closeOverlay, Modifier.fillMaxWidth()) },
    ) {
        if (choices?.isEmpty() == true) {
            Text(stringResource(R.string.no_playlists_yet), Modifier.padding(horizontal = 12.dp), style = Type.body)
        }
        for (choice in choices.orEmpty()) {
            MenuEntry(
                choice.name,
                {
                    model.closeOverlay()
                    model.addToPlaylist(choice, path)
                },
                enabled = !choice.hasSong,
                note = if (choice.hasSong) stringResource(R.string.already_added) else null,
            )
        }
    }
}

@Composable
private fun SaveQueue(model: MusicViewModel) {
    val name = rememberTextFieldState()
    val collection by model.collection.collectAsStateWithLifecycle()
    val problem = model.nameError.collectAsStateWithLifecycle().value?.let { stringResource(it) }
    val canSave = name.text.isNotBlank() && !collection.changing
    val save = { if (canSave) model.saveQueue(name.text.toString()) }
    Panel(
        stringResource(R.string.save_queue_title),
        model::closeOverlay,
        actions = {
            TextAction(
                stringResource(R.string.save),
                save,
                Modifier.fillMaxWidth(),
                enabled = canSave,
                prominent = true,
            )
            TextAction(stringResource(R.string.cancel), model::closeOverlay, Modifier.fillMaxWidth())
        },
    ) {
        Entry(
            name,
            stringResource(R.string.playlist_name),
            Modifier.fillMaxWidth(),
            problem,
            KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            onDone = save,
        )
        if (problem != null) {
            Text(
                problem,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = Type.small,
                color = Palette.warning,
            )
        }
    }
}

@Composable
private fun ImportSummary(result: ImportResult, onClose: () -> Unit) = Panel(
    stringResource(R.string.import_title),
    onClose,
    actions = { TextAction(stringResource(R.string.close), onClose, Modifier.fillMaxWidth(), prominent = true) },
) {
    LocalResources.current.importProblem(result)?.let { Text(it, style = Type.body) }
    if (result !is ImportResult.Finished) return@Panel
    if (result.imported.isNotEmpty()) {
        Text(stringResource(R.string.import_done, result.imported.size), Modifier.semantics { heading() }, style = Type.label)
        for (list in result.imported) {
            val songs = pluralStringResource(R.plurals.songs, list.songs, list.songs)
            val missing = pluralStringResource(R.plurals.import_missing, list.missing, list.missing)
            SummaryRow(list.name, if (list.missing == 0) songs else "$songs, $missing")
        }
    }
    if (result.skipped.isNotEmpty()) {
        Text(stringResource(R.string.import_skipped, result.skipped.size), Modifier.semantics { heading() }, style = Type.label)
        for (file in result.skipped) SummaryRow(file.path, stringResource(file.reason.message))
    }
}

@Composable
private fun SummaryRow(name: String, details: String) =
    Column(Modifier.semantics(mergeDescendants = true) {}.padding(vertical = 2.dp)) {
        Text(name, style = Type.body)
        Text(details, style = Type.small)
    }
