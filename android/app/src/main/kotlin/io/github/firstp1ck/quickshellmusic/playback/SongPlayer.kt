package io.github.firstp1ck.quickshellmusic.playback

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.Clock
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import io.github.firstp1ck.quickshellmusic.library.LibraryRepository
import kotlinx.coroutines.runBlocking
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InterruptedIOException

/** Creates the player for [songUri] items, with everything a music app owes the rest of the phone. */
@SuppressLint("VisibleForTests") // Only tests pass another clock.
@OptIn(UnstableApi::class)
internal fun songPlayer(
    context: Context,
    library: LibraryRepository,
    clock: Clock = Clock.DEFAULT,
    renderers: RenderersFactory = audioOnly(context),
): ExoPlayer {
    Log.setLogger(LogWithoutSongs)
    val files = ResolvingDataSource.Factory(
        DataSource.Factory { ContentDataSource(context) },
        ResolvingDataSource.Resolver { it.atDocument(library) },
    )
    // Some formats, such as plain AAC, can only be searched by assuming a constant bit rate.
    val formats = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
    val sources = ProgressiveMediaSource.Factory(files, formats)
        // Waiting does not repair a local file, so a broken song is skipped after one more try.
        .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(1))
    val music = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()
    return ExoPlayer.Builder(context, renderers, sources)
        .setClock(clock)
        .setAudioAttributes(music, /* handleAudioFocus = */ true)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .build()
}

@OptIn(UnstableApi::class)
private fun audioOnly(context: Context) = RenderersFactory { handler, _, audio, _, _ ->
    arrayOf(MediaCodecAudioRenderer(context, MediaCodecSelector.DEFAULT, handler, audio))
}

/** Runs on the player's loading thread, so a changed folder needs no change to the queue. */
@OptIn(UnstableApi::class)
private fun DataSpec.atDocument(library: LibraryRepository): DataSpec {
    val path = songPath(uri)
    val document = try {
        runBlocking { library.documentUris(listOf(path)) }[path]
    } catch (_: InterruptedException) {
        throw InterruptedIOException()
    }
    return withUri(document ?: throw FileNotFoundException("The song is not in the library"))
}

/** Blocks. Closes the file at once. */
internal fun ContentResolver.canOpen(file: Uri): Boolean = try {
    openFileDescriptor(file, "r").use { it != null }
} catch (_: IOException) {
    false
} catch (_: RuntimeException) {
    // Whatever another app's file provider throws, for example a SecurityException.
    false
}

/**
 * Media3's messages can contain a file's address or its tags, which must not reach the phone's log.
 * Tag, level and the kinds of exceptions remain.
 */
@OptIn(UnstableApi::class)
private object LogWithoutSongs : Log.Logger {
    override fun d(tag: String, message: String, throwable: Throwable?) =
        Log.Logger.DEFAULT.d(tag, kinds(throwable), null)

    override fun i(tag: String, message: String, throwable: Throwable?) =
        Log.Logger.DEFAULT.i(tag, kinds(throwable), null)

    override fun w(tag: String, message: String, throwable: Throwable?) =
        Log.Logger.DEFAULT.w(tag, kinds(throwable), null)

    override fun e(tag: String, message: String, throwable: Throwable?) =
        Log.Logger.DEFAULT.e(tag, kinds(throwable), null)

    private fun kinds(throwable: Throwable?): String =
        generateSequence(throwable) { it.cause }.take(5).joinToString(" < ") { it.javaClass.name }
            .ifEmpty { "Message withheld" }
}
