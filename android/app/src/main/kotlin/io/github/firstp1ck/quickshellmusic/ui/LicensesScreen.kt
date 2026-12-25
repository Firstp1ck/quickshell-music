package io.github.firstp1ck.quickshellmusic.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.firstp1ck.quickshellmusic.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun LicensesScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val resources = LocalResources.current
    // One item per paragraph, because the whole text would be laid out at once.
    val paragraphs by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) {
            resources.openRawResource(R.raw.licenses).bufferedReader().use { it.readText() }.trim().split("\n\n")
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_back, stringResource(R.string.back), onClose)
            Text(stringResource(R.string.licenses), Modifier.semantics { heading() }, style = Type.title)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(paragraphs) { paragraph ->
                val title = paragraph.removePrefix("# ")
                if (title == paragraph) {
                    Text(paragraph, Modifier.padding(8.dp), style = Type.small)
                } else {
                    Text(title, Modifier.padding(8.dp).semantics { heading() }, style = Type.label)
                }
            }
        }
    }
}
