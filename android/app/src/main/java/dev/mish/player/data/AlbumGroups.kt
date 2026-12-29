package dev.mish.player.data

import android.graphics.Bitmap
import dev.mish.player.Track

data class AlbumGroup(
    val id: String,
    val title: String,
    val artist: String,
    val artwork: Bitmap?,
    val tracks: List<Track>,
)

/** Groups songs into albums, keeping the order albums first appear in the library. */
fun albumGroups(tracks: List<Track>): List<AlbumGroup> {
    val order = mutableListOf<String>()
    val builders = LinkedHashMap<String, AlbumGroup>()
    for (track in tracks) {
        val albumName = track.album.trim()
        val artistName = track.artist.trim()
        val title = albumName.ifEmpty { "Unknown Album" }
        val artist = artistName.ifEmpty { "Unknown Artist" }
        val key = "$artist\u001F$title"
        val existing = builders[key]
        if (existing != null) {
            builders[key] = existing.copy(
                artwork = existing.artwork ?: track.artwork,
                tracks = existing.tracks + track,
            )
        } else {
            order += key
            builders[key] = AlbumGroup(key, title, artist, track.artwork, listOf(track))
        }
    }
    return order.mapNotNull { builders[it] }
}
