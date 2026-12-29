package dev.mish.player.net

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

data class LyricLine(val id: Int, val time: Double, val text: String)

private data class LyricsResult(val plain: String?, val synced: List<LyricLine>)

/** Fetches lyrics from lrclib.net and parses LRC timestamps. */
class LyricsController {
    var lyrics by mutableStateOf<String?>(null)
        private set
    var syncedLines by mutableStateOf<List<LyricLine>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    private var currentKey: String? = null
    private var requestId = UUID.randomUUID()
    private val cache = HashMap<String, LyricsResult>()

    fun clear() {
        requestId = UUID.randomUUID()
        currentKey = null
        lyrics = null
        syncedLines = emptyList()
        errorMessage = null
        isLoading = false
    }

    suspend fun load(artistRaw: String, titleRaw: String) {
        val artist = artistRaw.trim()
        val title = titleRaw.trim()
        if (artist.isEmpty() || title.isEmpty() || artist == "Unknown Artist" || title == "Unknown Title") {
            clear()
            errorMessage = "Track information is missing."
            return
        }
        val key = "${artist.lowercase()}|${title.lowercase()}"
        if (currentKey == key) return
        currentKey = key
        val id = UUID.randomUUID()
        requestId = id
        lyrics = null
        syncedLines = emptyList()
        errorMessage = null
        isLoading = true
        try {
            val result = cache[key] ?: fetch(artist, title).also { if (it != null) cache[key] = it }
            if (requestId != id) return
            if (result == null) {
                errorMessage = "Lyrics weren't found for this song."
                return
            }
            syncedLines = result.synced
            lyrics = result.plain ?: result.synced.takeIf { it.isNotEmpty() }?.joinToString("\n") { it.text }
            if (lyrics?.isBlank() == true) lyrics = null
            if (result.synced.isEmpty()) {
                errorMessage = if (lyrics == null) "No lyrics available for this song."
                else "Lyrics found, but synced timing isn't available."
            }
        } catch (_: Exception) {
            if (requestId != id) return
            errorMessage = "Couldn't load lyrics. Check your connection."
        } finally {
            if (requestId == id) isLoading = false
        }
    }

    private suspend fun fetch(artist: String, title: String): LyricsResult? = withContext(Dispatchers.IO) {
        val url = URL(
            "https://lrclib.net/api/get?artist_name=" + URLEncoder.encode(artist, "UTF-8") +
                "&track_name=" + URLEncoder.encode(title, "UTF-8")
        )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "Mish Android Music Player")
        }
        try {
            if (conn.responseCode !in 200..299) return@withContext null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(text)
            val plain = json.optString("plainLyrics").takeIf { it.isNotEmpty() && it != "null" }
            val syncedRaw = json.optString("syncedLyrics").takeIf { it.isNotEmpty() && it != "null" } ?: ""
            LyricsResult(plain, parseLrc(syncedRaw))
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private val LRC_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d+))?]\s*(.*)""")

        fun parseLrc(input: String): List<LyricLine> {
            val lines = mutableListOf<LyricLine>()
            for (raw in input.lines()) {
                for (m in LRC_REGEX.findAll(raw)) {
                    val minutes = m.groupValues[1].toDoubleOrNull() ?: continue
                    val seconds = m.groupValues[2].toDoubleOrNull() ?: continue
                    val fraction = m.groupValues[3].takeIf { it.isNotEmpty() }?.let { "0.$it".toDoubleOrNull() } ?: 0.0
                    lines += LyricLine(lines.size, minutes * 60 + seconds + fraction, m.groupValues[4])
                }
            }
            return lines.sortedBy { it.time }
        }
    }
}
