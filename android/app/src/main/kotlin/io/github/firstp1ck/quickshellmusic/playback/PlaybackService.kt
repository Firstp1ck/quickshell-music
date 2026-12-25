package io.github.firstp1ck.quickshellmusic.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.firstp1ck.quickshellmusic.MusicApp
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException

/** Keeps the music playing without the screen, and offers it to the rest of the phone. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var queue: QueuePlayer
    private lateinit var session: MediaSession
    private val inForeground = MutableStateFlow(false)
    private val stopPlayback: suspend () -> Unit = { queue.stopForFolderChange() }

    /**
     * Hands the queue to the app's own screen. Another app that binds gets a proxy without any
     * function, because this object only exists in the app's process.
     */
    internal class LocalBinder(val queue: QueuePlayer, private val inForeground: StateFlow<Boolean>) : Binder() {
        /**
         * Returns when the service no longer needs the screen's connection: every command given before
         * has finished, and music that they started keeps the service alive by itself.
         */
        suspend fun awaitCommands() {
            queue.awaitCommands()
            combine(inForeground, queue.state) { safe, _ -> safe || !queue.isWanted }.first { it }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val app = application as MusicApp
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val player = songPlayer(this, app.library)
        queue = QueuePlayer(player, scope, app.library, app.playlists, app.queue, app.playbackWriter, contentResolver)
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_notification) },
        )
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(
            this,
            PublicPlayer(player, queue, app.library, scope, getString(R.string.private_track)),
        )
            .setCallback(PublicAccess)
            .setSessionActivity(openApp)
            .build()
        // Normally the first controller does this, but the app's screen does not use one.
        addSession(session)
        setListener(ForegroundDenied())
        app.stopPlayback = stopPlayback
        queue.start()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onBind(intent: Intent?): IBinder? {
        val binder = super.onBind(intent)
        return if (intent?.action == ACTION_BIND_SCREEN) LocalBinder(queue, inForeground) else binder
    }

    override fun onUpdateNotificationAsync(
        session: MediaSession,
        startInForegroundRequired: Boolean,
    ): ListenableFuture<Void?> {
        val update = super.onUpdateNotificationAsync(session, startInForegroundRequired)
        update.addListener({ inForeground.value = startInForegroundRequired && update.succeeded() }, mainExecutor)
        return update
    }

    private fun ListenableFuture<Void?>.succeeded(): Boolean = try {
        Futures.getDone(this)
        true
    } catch (_: ExecutionException) {
        false
    } catch (_: CancellationException) {
        false
    }

    /** Android could end a playing service at any moment if it may not run in the foreground. */
    private inner class ForegroundDenied : Listener {
        override fun onForegroundServiceStartNotAllowedException() {
            queue.pause()
            queue.saveNow()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        queue.saveNow()
        if (!queue.isWanted) pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        val app = application as MusicApp
        if (app.stopPlayback === stopPlayback) app.stopPlayback = {}
        clearListener()
        session.release()
        queue.release()
        super.onDestroy()
    }

    internal companion object {
        const val ACTION_BIND_SCREEN = "io.github.firstp1ck.quickshellmusic.BIND_SCREEN"
    }
}
