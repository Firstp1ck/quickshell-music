package io.github.firstp1ck.quickshellmusic.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.firstp1ck.quickshellmusic.MusicApp

class MainActivity : ComponentActivity() {
    private val model: MusicViewModel by viewModels {
        viewModelFactory { initializer { MusicViewModel(application as MusicApp, createSavedStateHandle()) } }
    }
    private val folderPicker = registerForActivityResult(OpenMusicFolder()) { it?.let(model::choose) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent { MusicUi(model, ::chooseFolder) }
    }

    override fun onStart() {
        super.onStart()
        model.player.connect()
    }

    override fun onStop() {
        // The next instance uses the same connection.
        if (!isChangingConfigurations) model.player.disconnect()
        super.onStop()
    }

    private fun chooseFolder() = try {
        folderPicker.launch(MUSIC)
    } catch (_: ActivityNotFoundException) {
        model.noFolderPicker()
    }

    /** Offers only folders on the phone, because songs have to be read without a network. */
    private class OpenMusicFolder : ActivityResultContracts.OpenDocumentTree() {
        override fun createIntent(context: Context, input: Uri?): Intent =
            super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    }

    private companion object {
        /** Where the picker opens. Android ignores it if the folder does not exist. */
        val MUSIC: Uri =
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music")
    }
}
