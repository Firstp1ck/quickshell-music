package io.github.firstp1ck.quickshellmusic.ui

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.graphics.Insets
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.WindowInsets
import androidx.activity.ComponentDialog
import androidx.annotation.OptIn
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import io.github.firstp1ck.quickshellmusic.FakeDocuments
import io.github.firstp1ck.quickshellmusic.MusicApp
import io.github.firstp1ck.quickshellmusic.library.NewFolder
import io.github.firstp1ck.quickshellmusic.playback.PlaybackService
import io.github.firstp1ck.quickshellmusic.playback.PlayerRig
import io.github.firstp1ck.quickshellmusic.playback.RecordedMediaSession
import io.github.firstp1ck.quickshellmusic.read
import io.github.firstp1ck.quickshellmusic.test
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** The real app on an in-memory folder, used through its screen. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [RecordedMediaSession::class], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class ScreenTest {
    @get:Rule(order = 0)
    val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    protected val app = ApplicationProvider.getApplicationContext<Application>() as MusicApp
    protected val documents = FakeDocuments.install()
    protected lateinit var activity: ActivityController<MainActivity>
    private lateinit var service: ServiceController<PlaybackService>

    @Before
    fun forgetSessions() = RecordedMediaSession.forget()

    private fun startService() {
        service = Robolectric.buildService(PlaybackService::class.java).create()
        val intent = Intent(app, PlaybackService::class.java).setAction(PlaybackService.ACTION_BIND_SCREEN)
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, PlaybackService::class.java),
            service.get().onBind(intent),
        )
    }

    @After
    fun close() {
        if (::activity.isInitialized) activity.pause().stop().destroy()
        if (::service.isInitialized) service.destroy()
    }

    /** A folder with these files. Songs are ten seconds long, everything else is given as text. */
    protected fun folder(vararg songs: String, name: String = "music", texts: Map<String, String> = emptyMap()): Uri {
        val tree = documents.root(name)
        // Newest first is the first sorting, so the order here is the order on the screen.
        songs.forEachIndexed { index, path ->
            documents.file(tree, path, modifiedAt = 1_000_000L - index * 1_000).content = SONG
        }
        texts.forEach { (path, text) -> documents.file(tree, path).content = text.toByteArray() }
        return tree
    }

    /**
     * Starts the app with a folder that is already chosen and read.
     *
     * @param files adds more files
     */
    protected fun openWith(
        vararg songs: String,
        texts: Map<String, String> = emptyMap(),
        files: (Uri) -> Unit = {},
        prepare: suspend () -> Unit = {},
    ): Uri {
        val tree = folder(*songs, texts = texts)
        files(tree)
        test {
            assertNull(app.folder.choose(tree, NewFolder.SAME_COLLECTION))
            app.scanner.start().await()
            prepare()
        }
        open()
        return tree
    }

    protected fun open(saved: Bundle? = null) {
        // Not earlier, because it reads the stored queue when it starts.
        if (!::service.isInitialized) startService()
        activity = Robolectric.buildActivity(MainActivity::class.java)
        if (saved == null) activity.setup() else activity.setup(saved)
    }

    protected fun rotate() {
        activity.recreate()
    }

    /** Ends the app's process as Android does in the background, and opens the app again. */
    protected fun restart() {
        val saved = Bundle()
        activity.pause().stop().saveInstanceState(saved).destroy()
        open(saved)
    }

    /** Opens a keyboard over the lower part of the screen, whose height is in dp. */
    protected fun openKeyboard(height: Int) = compose.runOnIdle {
        val pixels = (height * app.resources.displayMetrics.density).toInt()
        val insets = WindowInsets.Builder()
            .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, pixels))
            .setVisible(WindowInsets.Type.ime(), true)
            .build()
        activity.get().window.decorView.dispatchApplyWindowInsets(insets)
    }

    protected fun back() = compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }

    /** A menu or question is its own window, so back does not reach the activity. */
    protected fun backFromDialog() = compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }

    protected fun text(@StringRes id: Int, vararg values: Any): String = app.getString(id, *values)

    protected fun plural(@PluralsRes id: Int, count: Int): String = app.resources.getQuantityString(id, count, count)

    protected fun until(condition: () -> Boolean) = try {
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("It did not happen within 10 seconds. The screen shows: ${allTexts()}", e)
    }

    private fun allTexts() = compose.onAllNodes(SemanticsMatcher("any") { true }).fetchSemanticsNodes(false).flatMap {
        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map(AnnotatedString::text) +
            it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    protected fun isShown(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes(false).isNotEmpty()

    /** Waits for it, because lists and results come from other threads. */
    protected fun find(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        until { isShown(matcher) }
        return compose.onAllNodes(matcher).onFirst()
    }

    protected fun see(text: String) = find(hasText(text, substring = true))

    protected fun see(@StringRes id: Int) = see(text(id))

    protected fun waitUntilGone(matcher: SemanticsMatcher) = until { !isShown(matcher) }

    protected fun waitUntilGone(text: String) = waitUntilGone(hasText(text, substring = true))

    /** Taps a button, a menu entry or a row with this text or spoken name. */
    protected fun tap(name: String) {
        find((hasText(name) or hasContentDescription(name)) and hasClickAction()).performClick()
    }

    protected fun tap(@StringRes id: Int) = tap(text(id))

    protected fun row(title: String) = find(isRow(title))

    protected fun isRow(title: String) = hasText(title) and hasClickAction()

    protected fun openMenu(title: String) {
        row(title).performSemanticsAction(SemanticsActions.OnLongClick)
    }

    /** Titles of the rows on the screen, from top to bottom. */
    protected fun rows(vararg titles: String): List<String> =
        compose.onAllNodes(hasClickAction()).fetchSemanticsNodes(false)
            .sortedBy { it.positionInRoot.y }
            .mapNotNull { node ->
                val texts = node.config.getOrNull(SemanticsProperties.Text)
                texts?.map { it.text }?.find { it in titles }
            }

    /** Answers the folder picker that the app has opened. */
    protected fun pick(tree: Uri?) {
        val screen = shadowOf(activity.get() as Activity)
        until { screen.peekNextStartedActivityForResult() != null }
        val request = screen.nextStartedActivityForResult.intent
        check(request.action == Intent.ACTION_OPEN_DOCUMENT_TREE)
        val result = if (tree == null) Activity.RESULT_CANCELED else Activity.RESULT_OK
        screen.receiveResult(request, result, tree?.let { Intent().setData(it) })
    }

    protected suspend fun playlistsByName(): Map<String, List<String>> =
        app.playlists.playlists.first().associate { it.name to it.paths }

    protected fun favorites(): List<String> = read { app.library.songs.first().filter { it.favorite }.map { it.path } }

    protected companion object {
        val SONG: ByteArray = PlayerRig.wav(10)
    }
}
