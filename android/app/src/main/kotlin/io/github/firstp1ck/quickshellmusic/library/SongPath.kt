package io.github.firstp1ck.quickshellmusic.library

private val AUDIO = setOf(
    "mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav",
    "aiff", "aif", "alac", "ape", "wv", "wma", "mpc",
)

/** Whether a song must stay hidden outside the app: any part of its [path] is `.NSFW`. */
fun isPrivatePath(path: String): Boolean = path.split('/').any { it == ".NSFW" }

/** The title of a song without a title tag. */
fun fallbackTitle(path: String): String {
    val name = path.substringAfterLast('/')
    return name.substring(0, extensionStart(name))
}

/** The album of a song without an album tag. Empty for a file directly in the music folder. */
fun fallbackAlbum(path: String): String = path.substringBeforeLast('/', "").substringAfterLast('/')

internal fun isAudioName(name: String): Boolean = extension(name) in AUDIO

internal fun isPlaylistName(name: String): Boolean = extension(name) == "m3u8"

private fun extension(name: String): String = name.substring(extensionStart(name)).removePrefix(".").lowercase()

// A leading dot marks a hidden file, not an extension.
private fun extensionStart(name: String): Int = name.lastIndexOf('.').let { if (it > 0) it else name.length }
