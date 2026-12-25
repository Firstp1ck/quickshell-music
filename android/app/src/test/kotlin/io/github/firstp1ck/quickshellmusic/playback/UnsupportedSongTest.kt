package io.github.firstp1ck.quickshellmusic.playback

import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A phone that can read the file but has no decoder for its sound. */
@RunWith(RobolectricTestRunner::class)
class UnsupportedSongTest {
    @get:Rule
    val rig = PlayerRig(ShadowMediaCodecConfig.withNoDefaultSupportedCodecs())

    @Before
    fun decodeOnlyWav() = rig.codecs.addDecoders(ShadowMediaCodecConfig.CODEC_INFO_RAW)

    @Test
    fun `a song without a decoder is skipped instead of playing silence`() {
        rig.songs("odd.mp3", "good.mp3")
        rig.app.documents.find("odd.mp3").content = checkNotNull(javaClass.getResource("/tagged.mp3")).readBytes()
        rig.andSettle { add("odd.mp3") }
        rig.andSettle { add("good.mp3") }
        rig.andPlay { play() }
        assertEquals("good.mp3", rig.currentPath)
        assertEquals(listOf<PlayerEvent>(PlayerEvent.SongFailed("odd.mp3")), rig.events)
    }
}
