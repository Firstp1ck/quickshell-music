package io.github.firstp1ck.quickshellmusic.playback

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowPowerManager
import java.io.PrintWriter
import java.io.StringWriter

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class SongPlayerTest {
    @get:Rule
    val rig = PlayerRig()

    private fun play() {
        rig.songs("A.mp3")
        rig.andPlay { addAndPlay("A.mp3") }
    }

    @Test
    fun `an interruption pauses the music and gives it back`() {
        play()
        val audio = shadowOf(rig.app.context.getSystemService(AudioManager::class.java))
        val focus = audio.lastAudioFocusRequest
        assertEquals(AudioManager.AUDIOFOCUS_GAIN, focus.durationHint)
        assertEquals(C.USAGE_MEDIA to C.AUDIO_CONTENT_TYPE_MUSIC, rig.player.audioAttributes.let { it.usage to it.contentType })

        focus.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        rig.settle()
        assertFalse(rig.state.playing)
        assertTrue(rig.queue.isWanted)
        rig.listen(20_000)
        assertEquals(0, rig.plays("A.mp3"))
        focus.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        rig.settle()
        assertTrue(rig.state.playing)

        focus.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        rig.settle()
        assertFalse(rig.queue.isWanted)
    }

    @Test
    fun `unplugged headphones pause the music`() {
        play()
        rig.app.context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        rig.settle()
        rig.until { !rig.queue.isWanted }
        assertFalse(rig.state.playing)
    }

    @Test
    fun `the phone stays awake only while music plays`() {
        val app = rig.app.context
        val requested = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        shadowOf(app as Application).grantPermissions(*requested.requestedPermissions)
        play()
        rig.until { ShadowPowerManager.getLatestWakeLock()?.isHeld == true }
        rig.andSettle { pause() }
        rig.until { !ShadowPowerManager.getLatestWakeLock().isHeld }
    }

    @Test
    fun `a broken song's name and address stay out of the phone's log`() {
        rig.songs("secret.mp3" to null, "gone.mp3" to 60)
        rig.andSettle { add("secret.mp3") }
        rig.andSettle { add("gone.mp3") }
        rig.app.documents.nodes.remove(rig.app.documents.find("gone.mp3").id)
        ShadowLog.clear()
        rig.andSettle { play() }
        rig.listenUntil { rig.events.size == 2 }

        val log = ShadowLog.getLogs().joinToString("\n") { entry ->
            val trace = StringWriter().also { entry.throwable?.printStackTrace(PrintWriter(it)) }
            "${entry.tag} ${entry.msg} $trace"
        }
        assertTrue(log, "Playback error" in log)
        for (word in listOf("secret", "gone", "content:", "doc-")) assertFalse(log, word in log)
    }
}
