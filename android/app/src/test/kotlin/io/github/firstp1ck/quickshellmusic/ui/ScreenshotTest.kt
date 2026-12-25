package io.github.firstp1ck.quickshellmusic.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import io.github.firstp1ck.quickshellmusic.FakeDocuments
import io.github.firstp1ck.quickshellmusic.R
import io.github.firstp1ck.quickshellmusic.playback.PlayerRig
import io.github.firstp1ck.quickshellmusic.playback.QueueRow
import io.github.firstp1ck.quickshellmusic.read
import io.github.firstp1ck.quickshellmusic.test
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer

/** Draws every screen into the folder named by SCREENSHOTS, for looking at them. Does nothing without it. */
class ScreenshotTest : ScreenTest() {
    private val output: String? = System.getenv("SCREENSHOTS")

    @Before
    fun prepare() {
        assumeNotNull(output)
        DataSource.setFileDescriptorTransform { file, _ ->
            val channel = FileInputStream(file).channel
            val bytes = ByteBuffer.allocate(channel.size().toInt())
            channel.read(bytes, 0)
            bytes.array().contentHashCode().toString()
        }
    }

    private val songs = listOf(
        Triple("Paper Lanterns", "The Quiet Hours", "Midnight Garden"),
        Triple("Harbour Lights at the End of a Very Long Summer Evening", "Northern Sails and the Orchestra", "Tides"),
        Triple("Glass Mountain", "Ada Rivers", "Elevations"),
        Triple("Slow Morning", "The Quiet Hours", "Midnight Garden"),
        Triple("Copper Sky", "Juniper Lane", "Fields"),
        Triple("Undertow", "Northern Sails", "Tides"),
        Triple("First Snow", "Ada Rivers", "Elevations"),
        Triple("Night Train", "Juniper Lane", "Fields"),
        Triple("Satellites", "Low Orbit", "Apogee"),
        Triple("Descent", "Low Orbit", "Apogee"),
        Triple("Wildflowers", "Juniper Lane", ""),
        Triple("Lighthouse", "Northern Sails", "Tides"),
        Triple("Ember", "The Quiet Hours", "Afterglow"),
        Triple("Cartography", "Ada Rivers", "Elevations"),
    )

    private fun path(title: String) = "Music/$title.mp3"

    private fun tag(node: FakeDocuments.Node, song: Triple<String, String, String>, length: Long) {
        val source = DataSource.toDataSource(node.content!!.contentHashCode().toString())
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_TITLE, song.first)
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_ARTIST, song.second)
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_ALBUM, song.third)
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_DURATION, length.toString())
    }

    private fun library() = openWith(texts = emptyMap(), files = { tree ->
        songs.forEachIndexed { index, song ->
            val node = documents.file(tree, path(song.first), modifiedAt = 1_000_000L - index * 1_000)
            node.content = PlayerRig.wav(8)
            tag(node, song, 151_000L + index * 17_300)
        }
    }) {
        for (index in listOf(0, 2, 5)) app.library.toggleFavorite(path(songs[index].first))
        app.playlists.create("Evening", songs.take(5).map { path(it.first) })
        app.playlists.create("Road trip", songs.drop(4).map { path(it.first) })
        val state = app.queue.load()
        for ((time, index) in listOf(3, 0, 8, 2, 0).withIndex()) {
            val counted = state.state.copy(listenId = time + 1L, counted = true)
            app.history.recordPlay(state.collection, path(songs[index].first), 1_000L + time, counted)
        }
        val rows = listOf(0, 1, 4, 0, 6, 7).mapIndexed { index, song ->
            QueueRow(index + 1L, path(songs[song].first), index)
        }
        app.queue.save(state.collection, rows, state.state.copy(currentRowId = 1, positionMs = 3_000, listenId = 9))
    }

    /** All windows of the app as one picture. */
    private fun shoot(name: String) {
        compose.waitForIdle()
        val views = ReflectionHelpers.getField<List<View>>(
            ReflectionHelpers.callStaticMethod<Any>(Class.forName("android.view.WindowManagerGlobal"), "getInstance"),
            "mViews",
        )
        val screen = activity.get().window.decorView
        val picture = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        compose.runOnUiThread {
            for (view in views.filter { it.isShown && it.width > 0 }) {
                val window = view.layoutParams as? WindowManager.LayoutParams
                val dims = window != null && window.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0
                val isDialog = view !== screen && dims
                canvas.save()
                if (isDialog) {
                    canvas.drawColor(0x99000000.toInt())
                    canvas.translate((screen.width - view.width) / 2f, (screen.height - view.height) / 2f)
                } else if (view !== screen && window != null) {
                    canvas.translate(window.x.toFloat(), window.y.toFloat())
                }
                view.draw(canvas)
                canvas.restore()
            }
        }
        File(output!!).mkdirs()
        File(output, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun setup() {
        open()
        see(R.string.setup_title)
        shoot("setup")
        tap(R.string.choose_music_folder)
        pick(folder("A.mp3", texts = mapOf("Mix.m3u8" to "A.mp3\ngone.mp3", "Old/Empty.m3u8" to "#EXTM3U", "Web.m3u8" to "/x/y.mp3")))
        see(R.string.offer_title)
        shoot("offer")
        tap(R.string.import_action)
        see(R.string.import_title)
        shoot("import-summary")
    }

    @Test
    fun portrait() = tour("")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(2f)
        tour("large-")
    }

    @Test
    fun landscape() {
        RuntimeEnvironment.setQualifiers("w891dp-h411dp-land-xhdpi")
        tour("landscape-")
    }

    @Test
    fun small() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-xhdpi")
        tour("small-")
    }

    @Test
    fun keyboard() {
        library()
        row("Slow Morning")
        openKeyboard(400)
        find(hasSetTextAction()).performTextReplacement("quiet")
        waitUntilGone(isRow("Undertow"))
        shoot("keyboard-library")
    }

    @Test
    fun keyboardLandscape() {
        RuntimeEnvironment.setQualifiers("w891dp-h411dp-land-xhdpi")
        library()
        row("Paper Lanterns")
        openKeyboard(220)
        shoot("keyboard-landscape")
        find(hasSetTextAction()).performTextReplacement("quiet")
        waitUntilGone(isRow("Harbour Lights at the End of a Very Long Summer Evening"))
        shoot("keyboard-landscape-search")
    }

    @Test
    fun playlistWithRepeatedSong() {
        library()
        test {
            val repeated = listOf(0, 1, 2, 3, 0).map { path(songs[it].first) }
            app.playlists.create("Encore", repeated)
        }
        tap(R.string.playlists)
        tap("Encore")
        tap("Slow Morning")
        until { read { app.queue.load().rows.size } == 5 }
        find(hasContentDescription(text(R.string.next))).performClick()
        until { read { app.queue.load().state.currentRowId == app.queue.load().rows.last().id } }
        shoot("playlist-repeated")
    }

    @Test
    fun smallLandscape() {
        RuntimeEnvironment.setQualifiers("w568dp-h320dp-land-xhdpi")
        library()
        tap(R.string.queue)
        row("Copper Sky")
        shoot("small-landscape")
        RuntimeEnvironment.setQualifiers("w891dp-h411dp-land-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        restart()
        row("Copper Sky")
        shoot("large-landscape")
    }

    private fun tour(prefix: String) {
        library()
        row("Paper Lanterns")
        see("0:03")
        shoot(prefix + "library")
        tap(text(R.string.song_menu, "Paper Lanterns"))
        see(R.string.play_now)
        shoot(prefix + "song-menu")
        tap(R.string.add_to_playlist)
        see(R.string.already_added)
        shoot(prefix + "choose-playlist")
        tap(R.string.cancel)
        tap(if (prefix == "large-") R.string.sort_songs else R.string.sort_newest)
        see(R.string.sort_title)
        shoot(prefix + "sort")
        tap(R.string.sort_most_played)
        until { !isShown(hasText(text(R.string.sort_title))) }
        until { rows(*songs.map { it.first }.toTypedArray()).first() == "Paper Lanterns" }
        shoot(prefix + "most-played")
        tap(R.string.queue)
        row("Copper Sky")
        shoot(prefix + "queue")
        tap(R.string.save_queue)
        find(hasSetTextAction()).performTextReplacement("Evening")
        tap(R.string.save)
        see(R.string.playlist_name_taken)
        shoot(prefix + "save-queue")
        tap(R.string.cancel)
        documents.remove(documents.find("Glass Mountain.mp3"))
        test { app.scanner.start().await() }
        tap(R.string.playlists)
        tap("Evening")
        see(R.string.missing_song)
        shoot(prefix + "playlists")
        tap(text(R.string.delete_playlist, "Evening"))
        see(R.string.delete_playlist_title)
        shoot(prefix + "delete-playlist")
        tap(R.string.cancel)
        tap(R.string.favorites)
        row("Undertow")
        shoot(prefix + "favorites")
        tap(R.string.last_played)
        row("Satellites")
        shoot(prefix + "last-played")
        tap(R.string.more)
        see(R.string.licenses)
        shoot(prefix + "more")
        tap(R.string.licenses)
        see("MIT License")
        shoot(prefix + "licenses")
        tap(R.string.back)
        tap(R.string.more)
        tap(R.string.change_folder)
        pick(folder(name = "empty"))
        see(R.string.same_collection_title)
        shoot(prefix + "same-collection")
        tap(R.string.same_collection_no)
        see(R.string.replace_collection_title)
        shoot(prefix + "replace-collection")
        tap(R.string.cancel)
        tap(R.string.more)
        tap(R.string.change_folder)
        pick(documents.root("empty too"))
        tap(R.string.same_collection_yes)
        see(R.string.folder_not_changed)
        shoot(prefix + "error")
    }
}
