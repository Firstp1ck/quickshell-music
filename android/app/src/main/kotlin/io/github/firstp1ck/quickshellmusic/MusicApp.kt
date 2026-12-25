package io.github.firstp1ck.quickshellmusic

import android.app.Application
import io.github.firstp1ck.quickshellmusic.data.MusicDatabase
import io.github.firstp1ck.quickshellmusic.library.FolderReader
import io.github.firstp1ck.quickshellmusic.library.FolderRepository
import io.github.firstp1ck.quickshellmusic.library.LibraryRepository
import io.github.firstp1ck.quickshellmusic.library.LibraryScanner
import io.github.firstp1ck.quickshellmusic.library.TagReader
import io.github.firstp1ck.quickshellmusic.playback.HistoryRepository
import io.github.firstp1ck.quickshellmusic.playback.PlaybackWriter
import io.github.firstp1ck.quickshellmusic.playback.QueueRepository
import io.github.firstp1ck.quickshellmusic.playlists.PlaylistImporter
import io.github.firstp1ck.quickshellmusic.playlists.PlaylistRepository
import io.github.firstp1ck.quickshellmusic.ui.CollectionWork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Holds the one instance of each repository that the interface and the playback service share. */
class MusicApp : Application() {
    private val database by lazy { MusicDatabase.open(this) }
    val folderReader by lazy { FolderReader(contentResolver) }
    val scanner by lazy {
        LibraryScanner(CoroutineScope(SupervisorJob() + Dispatchers.IO), database, folderReader, TagReader(this))
    }
    val folder by lazy {
        FolderRepository(contentResolver, database, folderReader, scanner, stopPlayback = { stopPlayback() })
    }
    val library by lazy { LibraryRepository(database) }
    val history by lazy { HistoryRepository(database) }
    val playlists by lazy { PlaylistRepository(database) }
    val playlistImporter by lazy { PlaylistImporter(contentResolver, database, folderReader, playlists) }
    val collection by lazy {
        CollectionWork(CoroutineScope(SupervisorJob() + Dispatchers.Default), folder, folderReader, scanner, playlistImporter)
    }
    val queue by lazy { QueueRepository(database) }
    internal val playbackWriter by lazy {
        PlaybackWriter(CoroutineScope(SupervisorJob() + Dispatchers.IO), database, queue, history)
    }

    /** Set by the playback service while it runs. See [FolderRepository] for what it has to guarantee. */
    @Volatile
    var stopPlayback: suspend () -> Unit = {}
}
