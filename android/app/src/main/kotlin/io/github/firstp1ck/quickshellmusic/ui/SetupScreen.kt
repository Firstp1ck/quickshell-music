package io.github.firstp1ck.quickshellmusic.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.firstp1ck.quickshellmusic.R

/** The first start. */
@Composable
internal fun SetupScreen(model: MusicViewModel, onChooseFolder: () -> Unit) {
    val collection by model.collection.collectAsStateWithLifecycle()
    val notices by model.notices.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.logo), contentDescription = null, Modifier.size(48.dp))
            Text(stringResource(R.string.setup_title), Modifier.semantics { heading() }, style = Type.title)
        }
        Text(stringResource(R.string.setup_text), style = Type.body)
        Text(stringResource(R.string.setup_hint), style = Type.small)
        TextAction(
            stringResource(R.string.choose_music_folder),
            onChooseFolder,
            Modifier.fillMaxWidth(),
            enabled = !collection.changing,
            prominent = true,
        )
        if (collection.changing) Progress(stringResource(R.string.checking_folder), null)
        collection.changeError?.let { Problem(stringResource(it.message), model::closeChangeError) }
        // The only message this screen can cause is an error.
        notices.error?.let { Problem(it, model::closeError) }
    }
}
