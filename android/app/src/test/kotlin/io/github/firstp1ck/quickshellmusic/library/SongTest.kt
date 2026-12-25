package io.github.firstp1ck.quickshellmusic.library

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SongTest {
    private fun song(
        path: String,
        title: String = fallbackTitle(path),
        artist: String = "",
        album: String = fallbackAlbum(path),
        modifiedAt: Long? = 0,
        plays: Int = 0,
        lastPlayedAt: Long = 0,
    ) = Song(path, title, artist, album, null, modifiedAt, plays, lastPlayedAt, false)

    private fun List<Song>.sorted(sort: SongSort) = inFolderOrder().search("", sort).map { it.path }

    @Test
    fun `sorts by folder ignoring case with private songs last`() {
        val songs = listOf("b/1.mp3", ".NSFW/a.mp3", "A/2.mp3", "a/1.mp3", "a/.NSFW/1.mp3", "z.NSFW/1.mp3").map(::song)
        assertEquals(
            listOf("a/1.mp3", "A/2.mp3", "b/1.mp3", "z.NSFW/1.mp3", ".NSFW/a.mp3", "a/.NSFW/1.mp3"),
            songs.sorted(SongSort.FOLDER),
        )
    }

    @Test
    fun `other sorts keep the folder order for ties`() {
        val songs = listOf(
            song(".NSFW/tie.mp3", title = "same"),
            song("c.mp3", title = "same"),
            song("B.mp3", title = "same"),
            song("last.mp3", title = "Älter", modifiedAt = 5, plays = 1, lastPlayedAt = 9),
            song("most.mp3", title = "zebra", modifiedAt = null, plays = 7, lastPlayedAt = 3),
            song("new.mp3", title = "Bravo", modifiedAt = 8),
        )
        val ties = arrayOf("B.mp3", "c.mp3")
        val hidden = ".NSFW/tie.mp3"
        assertEquals(listOf("new.mp3", "last.mp3", *ties, "most.mp3", hidden), songs.sorted(SongSort.NEWEST))
        assertEquals(listOf("most.mp3", "last.mp3", *ties, "new.mp3", hidden), songs.sorted(SongSort.MOST_PLAYED))
        assertEquals(listOf("last.mp3", "most.mp3", *ties, "new.mp3", hidden), songs.sorted(SongSort.LAST_PLAYED))
        assertEquals(listOf("last.mp3", "new.mp3", *ties, hidden, "most.mp3"), songs.sorted(SongSort.TITLE))
    }

    @Test
    fun `searches title, artist, album and path ignoring case`() {
        val songs = listOf(
            song("one/1.mp3", title = "Größe"),
            song("two/2.mp3", artist = "The Artist"),
            song("three/3.mp3", album = "Some Album"),
            song("Deep/Folder/4.mp3", album = "x"),
        ).inFolderOrder()
        fun found(query: String) = songs.search(query, SongSort.FOLDER).map { it.path }
        assertEquals(listOf("one/1.mp3"), found(" GRÖẞE "))
        assertEquals(listOf("two/2.mp3"), found("the art"))
        assertEquals(listOf("three/3.mp3"), found("SOME"))
        assertEquals(listOf("Deep/Folder/4.mp3"), found("deep/fold"))
        assertEquals(4, found("  ").size)
        assertEquals(emptyList<String>(), found("100%"))
    }

    @Test
    fun `compares letters like the desktop in order and search`() {
        val songs = listOf("Strat.mp3", "Straße.mp3").map(::song)
        assertEquals(listOf("Straße.mp3", "Strat.mp3"), songs.sorted(SongSort.FOLDER))

        val found = { query: String, title: String ->
            listOf(song("1.mp3", title = title)).search(query, SongSort.FOLDER).size
        }
        assertEquals(1, found("strasse", "Straße"))
        assertEquals(1, found("straße", "STRASSE"))
        assertEquals(1, found("STRAẞE", "Strasse"))
        assertEquals(1, found("ΟΔΟΣ", "ΟΔΟΣΑ"))
        // Python keeps the dotless i apart from the ordinary one.
        assertEquals(0, found("ışık", "işik"))
    }

    @Test
    fun `recognizes private paths by whole folder names`() {
        assertEquals(
            listOf(true, true, false, false),
            listOf(".NSFW/1.mp3", "a/.NSFW/b/1.mp3", "a.NSFW/1.mp3", ".nsfw/1.mp3").map(::isPrivatePath),
        )
    }
}
