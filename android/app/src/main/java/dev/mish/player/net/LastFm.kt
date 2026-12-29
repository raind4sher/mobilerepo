package dev.mish.player.net

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Mac

data class LastFMScrobble(
    val artist: String,
    val title: String,
    val album: String,
    val duration: Int,
    val timestamp: Int,
)

/**
 * Small Last.fm client, ported from the iOS app. Credentials and the session
 * key live in the app-private SharedPreferences file.
 */
object LastFm {
    private const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"
    private const val PREFS = "mish.lastfm"

    private var prefs: SharedPreferences? = null

    var lastStatus by mutableStateOf<String?>(null)
        private set

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        lastStatus = prefs?.getString("status", null)
    }

    private val p: SharedPreferences get() = prefs ?: error("LastFm.init not called")

    val savedApiKey: String get() = p.getString("apiKey", "") ?: ""
    val hasSavedSecret: Boolean get() = !(p.getString("secret", "") ?: "").isEmpty()
    private val sessionKey: String? get() = p.getString("sessionKey", null)?.takeIf { it.isNotEmpty() }
    val isConnected: Boolean get() = sessionKey != null
    val connectedUsername: String? get() = if (hasSessionKeyOnly()) p.getString("username", null) else null

    private fun hasSessionKeyOnly(): Boolean = sessionKey != null

    private fun secret(): String? = p.getString("secret", "")?.takeIf { it.isNotEmpty() }

    class LastFmException(message: String) : Exception(message)

    fun configure(apiKey: String, secret: String) {
        val cleanKey = apiKey.trim()
        val cleanSecret = secret.trim()
        if (cleanKey.isEmpty()) throw LastFmException("Enter your Last.fm API key first.")
        val oldKey = savedApiKey
        val oldSecret = p.getString("secret", "") ?: ""
        if (cleanSecret.isEmpty() && oldSecret.isEmpty()) {
            throw LastFmException("Enter your Last.fm API shared secret first.")
        }
        val editor = p.edit()
        if (cleanSecret.isNotEmpty()) editor.putString("secret", cleanSecret)
        editor.putString("apiKey", cleanKey)
        if (oldKey != cleanKey || (cleanSecret.isNotEmpty() && oldSecret != cleanSecret)) {
            editor.remove("sessionKey").remove("pendingToken").remove("username")
        }
        editor.apply()
    }

    suspend fun beginAuthorization(): URL {
        val apiKey = savedApiKey
        val secret = secret() ?: throw LastFmException("Enter your Last.fm API shared secret first.")
        if (apiKey.isEmpty()) throw LastFmException("Enter your Last.fm API key first.")
        val response = call(mapOf("api_key" to apiKey, "method" to "auth.getToken"), secret)
        val token = response.optString("token")
        if (token.isEmpty()) throw LastFmException("Last.fm returned an unexpected response.")
        p.edit().putString("pendingToken", token).apply()
        return URL(
            "https://www.last.fm/api/auth/?api_key=" + URLEncoder.encode(apiKey, "UTF-8") +
                "&token=" + URLEncoder.encode(token, "UTF-8")
        )
    }

    suspend fun finishAuthorization(): String {
        val token = p.getString("pendingToken", null)
            ?: throw LastFmException("No authorization is waiting. Tap Authorize Last.fm first.")
        val secret = secret() ?: throw LastFmException("Enter your Last.fm API shared secret first.")
        val response = call(
            mapOf(
                "api_key" to savedApiKey,
                "method" to "auth.getSession",
                "token" to token
            ),
            secret
        )
        val session = response.optJSONObject("session")
            ?: throw LastFmException("Last.fm returned an unexpected response.")
        val key = session.optString("key")
        val name = session.optString("name")
        if (key.isEmpty()) throw LastFmException("Last.fm returned an unexpected response.")
        p.edit()
            .putString("sessionKey", key)
            .putString("username", name)
            .remove("pendingToken")
            .apply()
        return name
    }

    fun disconnect() {
        p.edit().remove("sessionKey").remove("pendingToken").remove("username").remove("pendingScrobbles").apply()
        report("Disconnected.")
    }

    private fun report(message: String) {
        lastStatus = message
        p.edit().putString("status", message).apply()
    }

    fun isRealArtist(artist: String): Boolean {
        val clean = artist.trim()
        return clean.isNotEmpty() && !clean.equals("Unknown Artist", ignoreCase = true)
    }

    suspend fun updateNowPlaying(title: String, artist: String, album: String, durationSec: Double) {
        val secret = secret() ?: return
        val session = sessionKey ?: return
        if (savedApiKey.isEmpty()) return
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        if (cleanTitle.isEmpty() || !isRealArtist(cleanArtist)) return

        val params = mutableMapOf(
            "api_key" to savedApiKey,
            "method" to "track.updateNowPlaying",
            "sk" to session,
            "artist" to cleanArtist,
            "track" to cleanTitle,
        )
        val cleanAlbum = album.trim()
        if (cleanAlbum.isNotEmpty() && !cleanAlbum.equals("Unknown Album", ignoreCase = true)) {
            params["album"] = cleanAlbum
        }
        if (durationSec.isFinite() && durationSec > 0) {
            params["duration"] = durationSec.toInt().toString()
        }
        try {
            call(params, secret)
            report("Now Playing sent: $cleanArtist - $cleanTitle")
        } catch (e: Exception) {
            report("Now Playing failed: ${e.message ?: "unknown error"}")
        }
    }

    private suspend fun call(parameters: Map<String, String>, secret: String): JSONObject = withContext(Dispatchers.IO) {
        val signed = parameters.toMutableMap()
        signed["api_sig"] = signature(parameters, secret)
        signed["format"] = "json"
        val body = signed.toSortedMap().entries.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }
        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (json != null && json.has("error")) {
                throw LastFmException("Last.fm error ${json.optInt("error")}: ${json.optString("message", "Unknown error")}")
            }
            if (conn.responseCode !in 200..299) {
                throw LastFmException("Last.fm could not be reached. Check your connection and try again.")
            }
            json ?: throw LastFmException("Last.fm returned an unexpected response. Please try again.")
        } finally {
            conn.disconnect()
        }
    }

    private fun signature(parameters: Map<String, String>, secret: String): String {
        val joined = parameters.entries
            .filter { it.key != "format" && it.key != "callback" && it.key != "api_sig" }
            .sortedBy { it.key }
            .joinToString("") { "${it.key}${it.value}" } + secret
        return md5(joined)
    }

    private fun md5(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // MARK: Scrobble queue

    private val queueMutex = Mutex()

    private fun pending(): MutableList<LastFMScrobble> {
        val raw = p.getString("pendingScrobbles", null) ?: return mutableListOf()
        val list = mutableListOf<LastFMScrobble>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list += LastFMScrobble(
                    artist = o.optString("artist"),
                    title = o.optString("title"),
                    album = o.optString("album"),
                    duration = o.optInt("duration"),
                    timestamp = o.optInt("timestamp"),
                )
            }
        }
        return list
    }

    private fun savePending(items: List<LastFMScrobble>) {
        val arr = JSONArray()
        for (s in items) {
            arr.put(JSONObject().apply {
                put("artist", s.artist)
                put("title", s.title)
                put("album", s.album)
                put("duration", s.duration)
                put("timestamp", s.timestamp)
            })
        }
        p.edit().putString("pendingScrobbles", arr.toString()).apply()
    }

    suspend fun addScrobble(scrobble: LastFMScrobble) {
        if (!isConnected) return
        queueMutex.withLock {
            val list = pending()
            list += scrobble
            savePending(list)
        }
        flushScrobbles()
    }

    suspend fun flushScrobbles() {
        if (!isConnected) return
        queueMutex.withLock {
            while (true) {
                val list = pending()
                if (list.isEmpty()) return
                val secret = secret() ?: return
                val session = sessionKey ?: return
                val batch = list.take(50)
                val params = mutableMapOf(
                    "api_key" to savedApiKey,
                    "method" to "track.scrobble",
                    "sk" to session,
                )
                batch.forEachIndexed { i, item ->
                    params["artist[$i]"] = item.artist
                    params["track[$i]"] = item.title
                    params["timestamp[$i]"] = item.timestamp.toString()
                    params["duration[$i]"] = item.duration.toString()
                    if (item.album.isNotEmpty()) params["album[$i]"] = item.album
                }
                try {
                    val response = call(params, secret)
                    val attr = response.optJSONObject("scrobbles")?.optJSONObject("@attr")
                    val accepted = attr?.optString("accepted", "?") ?: "?"
                    val ignored = attr?.optString("ignored", "?") ?: "?"
                    savePending(list.drop(batch.size))
                    report("Scrobbles accepted: $accepted, ignored: $ignored")
                } catch (e: Exception) {
                    report("Scrobble failed: ${e.message ?: "unknown error"}")
                    return
                }
            }
        }
    }
}
