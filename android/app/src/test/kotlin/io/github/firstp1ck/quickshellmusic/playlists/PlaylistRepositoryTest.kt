package io.github.firstp1ck.quickshellmusic.playlists

import io.github.firstp1ck.quickshellmusic.TestApp
import io.github.firstp1ck.quickshellmusic.test
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlaylistRepositoryTest {
    @get:Rule
    val app = TestApp()

    private suspend fun playlist(name: String = "Mix") = app.playlists.playlists.first().single { it.name == name }

    @Test
    fun `removes a duplicate by position and closes the gap`() = test {
        app.playlists.create("Mix", listOf("A", "B", "A"))
        val seen = playlist()
        assertEquals(PlaylistResult.DONE, app.playlists.remove(seen.id, 0, "A", seen.paths))
        assertEquals(listOf("B", "A"), playlist().paths)

        val rows = app.database.openHelper.readableDatabase.query("SELECT position, path FROM playlist_entries ORDER BY position")
        rows.use {
            val stored = generateSequence { if (it.moveToNext()) it.getInt(0) to it.getString(1) else null }.toList()
            assertEquals(listOf(0 to "B", 1 to "A"), stored)
        }
    }

    @Test
    fun `rejects a stale edit`() = test {
        app.playlists.create("Mix", listOf("A", "B", "A"))
        val (id, _, seen) = playlist()
        // Position and song still match the last A, but it is no longer the one the user saw.
        for (stale in listOf(listOf("A", "A", "A"), listOf("A", "B"), listOf("A", "B", "A", "C"))) {
            assertEquals(PlaylistResult.CHANGED, app.playlists.remove(id, 0, "A", stale))
        }
        assertEquals(PlaylistResult.CHANGED, app.playlists.remove(id, 1, "A", seen))
        assertEquals(PlaylistResult.CHANGED, app.playlists.remove(id, 3, "A", seen))
        assertEquals(PlaylistResult.CHANGED, app.playlists.remove(id, -1, "A", seen))
        assertEquals(seen, playlist().paths)

        assertEquals(PlaylistResult.DONE, app.playlists.delete(id))
        assertEquals(PlaylistResult.CHANGED, app.playlists.delete(id))
        assertEquals(PlaylistResult.CHANGED, app.playlists.remove(id, 0, "A", seen))
        assertEquals(PlaylistResult.CHANGED, app.playlists.add(id, "A"))
        assertEquals(emptyList<Playlist>(), app.playlists.playlists.first())
    }

    @Test
    fun `adds a library song once`() = test {
        app.collection("new.mp3", "old.mp3")
        app.playlists.create("Mix", listOf("old.mp3", "missing.mp3"))
        val id = playlist().id
        assertEquals(PlaylistResult.DONE, app.playlists.add(id, "new.mp3"))
        assertEquals(PlaylistResult.ALREADY_IN_PLAYLIST, app.playlists.add(id, "new.mp3"))
        assertEquals(PlaylistResult.NOT_IN_LIBRARY, app.playlists.add(id, "gone.mp3"))
        assertEquals(listOf("old.mp3", "missing.mp3", "new.mp3"), playlist().paths)
    }

    @Test
    fun `creates valid names once and never overwrites`() = test {
        assertEquals(PlaylistResult.DONE, app.playlists.create("b", listOf("A")))
        assertEquals(PlaylistResult.DONE, app.playlists.create("a", listOf("B")))
        assertEquals(PlaylistResult.NAME_TAKEN, app.playlists.create("b", listOf("C")))
        assertEquals(PlaylistResult.NO_SONGS, app.playlists.create("c", emptyList()))
        for (name in listOf("", "  ", ".x", "a/b", "a\nb", "a\rb", "a\u0000b", "ä".repeat(101))) {
            assertEquals(name, PlaylistResult.INVALID_NAME, app.playlists.create(name, listOf("A")))
        }
        assertEquals(PlaylistResult.DONE, app.playlists.create("ä".repeat(100), listOf("A")))
        val all = app.playlists.playlists.first()
        assertEquals(listOf("a" to listOf("B"), "b" to listOf("A")), all.take(2).map { it.name to it.paths })
        assertEquals(3, all.size)
    }
}
