package dev.mish.player.net

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Finds and downloads audio for YouTube and SoundCloud links.
 *
 * YouTube: asks the YouTube Android VR player endpoint for the video's audio-only
 * streams and picks the best AAC (m4a) one.
 * SoundCloud: reads the track's public client id, resolves the track, then either
 * takes its direct stream or joins its HLS audio segments into one m4a file.
 */
object AudioDownloader {

    class ResolveException(message: String) : Exception(message)

    data class ResolvedAudio(
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val artworkUrl: String?,
        val extension: String,
        val streamUrl: String? = null,
        val hlsInitUrl: String? = null,
        val hlsSegments: List<String> = emptyList(),
    )

    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private const val YT_UA = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12; GB) gzip"
    private const val YT_URL = "https://www.youtube.com/youtubei/v1/player?key=AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w"
    private const val MAX_BYTES = 400L * 1024L * 1024L

    /** Pulls the first web link out of pasted text. */
    fun extractLink(input: String): String? {
        val match = Regex("""https?://[^\s<>"']+""").find(input.trim()) ?: return null
        val raw = match.value.trimEnd('.', ',', ';', ')', ']', '}', '"', '\'')
        return raw.takeIf { it.contains("://") }
    }

    suspend fun resolve(input: String): ResolvedAudio = withContext(Dispatchers.IO) {
        val link = extractLink(input) ?: throw ResolveException("Paste a YouTube or SoundCloud link.")
        val uri = Uri.parse(link)
        val host = (uri.host ?: "").lowercase()
        when {
            host == "youtu.be" || host.endsWith("youtube.com") || host.endsWith("youtube-nocookie.com") ->
                resolveYouTube(link)
            host.endsWith("soundcloud.com") -> resolveSoundCloud(link)
            else -> throw ResolveException("Only YouTube and SoundCloud links work right now.")
        }
    }

    // MARK: - YouTube

    private fun youtubeId(link: String): String? {
        val uri = Uri.parse(link)
        val host = (uri.host ?: "").lowercase()
        if (host.endsWith("youtu.be")) {
            return uri.pathSegments.firstOrNull()?.takeIf { it.length >= 6 }
        }
        uri.getQueryParameter("v")?.takeIf { it.length >= 6 }?.let { return it }
        val segments = uri.pathSegments
        val marker = segments.indexOfFirst { it == "shorts" || it == "embed" || it == "live" || it == "v" }
        if (marker >= 0 && marker + 1 < segments.size) return segments[marker + 1].takeIf { it.length >= 6 }
        return null
    }

    private fun resolveYouTube(link: String): ResolvedAudio {
        val id = youtubeId(link) ?: throw ResolveException("That YouTube link has no video id.")
        val body = JSONObject().apply {
            put("videoId", id)
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "ANDROID_VR")
                    put("clientVersion", "1.62.27")
                    put("androidSdkVersion", 32)
                    put("osName", "Android")
                    put("osVersion", "12")
                    put("deviceMake", "Oculus")
                    put("deviceModel", "Quest 3")
                    put("hl", "en")
                    put("gl", "US")
                })
            })
        }.toString()
        val text = httpText(
            YT_URL,
            method = "POST",
            body = body,
            headers = mapOf("Content-Type" to "application/json", "User-Agent" to YT_UA),
        )
        val json = runCatching { JSONObject(text.text) }.getOrElse {
            throw ResolveException("YouTube returned an unexpected response.")
        }
        val status = json.optJSONObject("playabilityStatus")?.optString("status") ?: ""
        if (status != "OK") {
            val reason = json.optJSONObject("playabilityStatus")?.optString("reason")?.trim().orEmpty()
            throw ResolveException(reason.ifEmpty { "YouTube will not play this video." })
        }
        val details = json.optJSONObject("videoDetails")
        val formats = json.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
        if (formats == null) throw ResolveException("No downloadable audio for this video.")
        var bestUrl: String? = null
        var bestBitrate = -1L
        for (i in 0 until formats.length()) {
            val f = formats.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType")
            if (!mime.startsWith("audio/") || !mime.contains("mp4")) continue
            val url = f.optString("url")
            if (url.isBlank()) continue
            val bitrate = f.optLong("bitrate", 0L)
            if (bitrate > bestBitrate) {
                bestBitrate = bitrate
                bestUrl = url
            }
        }
        val stream = bestUrl ?: throw ResolveException("No downloadable audio for this video.")

        val title = details?.optString("title")?.trim().orEmpty().ifEmpty { "YouTube audio" }
        val artist = details?.optString("author")?.trim().orEmpty().ifEmpty { "Unknown Artist" }
        val durationMs = (details?.optString("lengthSeconds")?.trim()?.toLongOrNull() ?: 0L) * 1000L
        var artwork: String? = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        val thumbs = details?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        if (thumbs != null) {
            var width = -1
            for (i in 0 until thumbs.length()) {
                val t = thumbs.optJSONObject(i) ?: continue
                val w = t.optInt("width", 0)
                val u = t.optString("url")
                if (u.isNotBlank() && w >= width) {
                    width = w
                    artwork = u
                }
            }
        }
        return ResolvedAudio(
            title = title,
            artist = artist,
            album = "YouTube",
            durationMs = durationMs,
            artworkUrl = artwork,
            extension = "m4a",
            streamUrl = stream,
        )
    }

    // MARK: - SoundCloud

    private fun resolveSoundCloud(link: String): ResolvedAudio {
        val page = httpText(link, headers = mapOf("User-Agent" to BROWSER_UA))
        val trackUrl = page.finalUrl
        var clientId = findClientId(page.text)
        if (clientId == null) {
            val assets = Regex("""https://a-v2\.sndcdn\.com/assets/[^"']+\.js""")
                .findAll(page.text).map { it.value }.distinct().take(12).toList()
            for (asset in assets) {
                val js = runCatching { httpText(asset, headers = mapOf("User-Agent" to BROWSER_UA)).text }.getOrNull() ?: continue
                clientId = findClientId(js)
                if (clientId != null) break
            }
        }
        val cid = clientId ?: throw ResolveException("Could not read SoundCloud right now. Try again.")

        val resolveUrl = "https://api-v2.soundcloud.com/resolve?url=" +
            URLEncoder.encode(trackUrl, "UTF-8") + "&client_id=" + cid
        val json = runCatching {
            JSONObject(httpText(resolveUrl, headers = mapOf("User-Agent" to BROWSER_UA)).text)
        }.getOrElse { throw ResolveException("That SoundCloud track could not be found.") }
        val kind = json.optString("kind")
        if (kind != "track") throw ResolveException("Paste one SoundCloud song link, not a playlist.")

        val title = json.optString("title").trim().ifEmpty { "SoundCloud audio" }
        val artist = json.optJSONObject("user")?.optString("username")?.trim().orEmpty().ifEmpty { "Unknown Artist" }
        val durationMs = json.optLong("duration", 0L)
        val artwork = soundCloudArtwork(json.optString("artwork_url"))
            ?: soundCloudArtwork(json.optJSONObject("user")?.optString("artwork_url").orEmpty())

        val transcodings = json.optJSONObject("media")?.optJSONArray("transcodings") ?: JSONArray()
        var progressive: JSONObject? = null
        var hlsAac: JSONObject? = null
        var hlsAacSq = false
        for (i in 0 until transcodings.length()) {
            val t = transcodings.optJSONObject(i) ?: continue
            val format = t.optJSONObject("format") ?: continue
            val protocol = format.optString("protocol")
            val mime = format.optString("mime_type")
            if (protocol == "progressive" && progressive == null) progressive = t
            if (protocol == "hls" && mime.startsWith("audio/mp4")) {
                val sq = t.optString("quality") == "sq"
                if (hlsAac == null || (sq && !hlsAacSq)) {
                    hlsAac = t
                    hlsAacSq = sq
                }
            }
        }
        val chosen = progressive ?: hlsAac
            ?: throw ResolveException("SoundCloud did not return a playable stream.")
        val chosenFormat = chosen.optJSONObject("format")
        val protocol = chosenFormat?.optString("protocol") ?: ""
        val mime = chosenFormat?.optString("mime_type") ?: ""
        val ext = if (mime.contains("mpeg") || mime.contains("mp3")) "mp3" else "m4a"
        val streamInfoUrl = chosen.optString("url") + "?client_id=" + cid
        val streamInfo = runCatching {
            JSONObject(httpText(streamInfoUrl, headers = mapOf("User-Agent" to BROWSER_UA)).text)
        }.getOrElse { throw ResolveException("SoundCloud did not return a playable stream.") }
        val streamUrl = streamInfo.optString("url")
        if (streamUrl.isBlank()) throw ResolveException("SoundCloud did not return a playable stream.")

        if (protocol == "progressive") {
            return ResolvedAudio(
                title = title, artist = artist, album = "SoundCloud", durationMs = durationMs,
                artworkUrl = artwork, extension = ext, streamUrl = streamUrl,
            )
        }

        val playlist = httpText(streamUrl, headers = mapOf("User-Agent" to BROWSER_UA)).text
        val base = URL(streamUrl)
        fun absolute(value: String): String = URL(base, value).toString()
        val init = Regex("""#EXT-X-MAP:URI="([^"]+)"""").find(playlist)?.groupValues?.get(1)?.let { absolute(it) }
        val segments = playlist.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { absolute(it) }
        if (segments.isEmpty()) throw ResolveException("SoundCloud did not return a playable stream.")
        return ResolvedAudio(
            title = title, artist = artist, album = "SoundCloud", durationMs = durationMs,
            artworkUrl = artwork, extension = ext, hlsInitUrl = init, hlsSegments = segments,
        )
    }

    /** SoundCloud serves 500x500 art at -t500x500; -t500 gives a 404. */
    private fun soundCloudArtwork(raw: String?): String? {
        if (raw.isNullOrBlank() || !raw.startsWith("http")) return null
        return Regex("""-(?:large|badge|small|tiny|crop|original)(\.(?:jpe?g|png))""", RegexOption.IGNORE_CASE)
            .replace(raw, "-t500x500$1")
    }

    private fun findClientId(text: String): String? =
        Regex("""client_id[=:"]+"?([A-Za-z0-9]{20,})""").find(text)?.groupValues?.get(1)

    // MARK: - Downloading

    suspend fun downloadToFile(resolved: ResolvedAudio, target: File, onProgress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val direct = resolved.streamUrl
            if (direct != null) downloadDirect(direct, target, onProgress)
            else downloadHls(resolved, target, onProgress)
        }

    private suspend fun downloadDirect(url: String, target: File, onProgress: (Float) -> Unit) {
        val conn = open(url, "GET", mapOf("User-Agent" to BROWSER_UA))
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw ResolveException("The audio server said no (HTTP $code). Try another link.")
            val total = conn.contentLengthLong
            if (total > MAX_BYTES) throw ResolveException("That file is too big to download.")
            val ctx = currentCoroutineContext()
            var read = 0L
            conn.inputStream.use { input ->
                FileOutputStream(target).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ctx.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        read += n
                        if (read > MAX_BYTES) throw ResolveException("That file is too big to download.")
                        if (total > 0) onProgress((read.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            if (read <= 0L) throw ResolveException("The download came back empty.")
            onProgress(1f)
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadHls(resolved: ResolvedAudio, target: File, onProgress: (Float) -> Unit) {
        val ctx = currentCoroutineContext()
        val totalParts = resolved.hlsSegments.size + (if (resolved.hlsInitUrl != null) 1 else 0)
        var done = 0
        var written = 0L
        FileOutputStream(target).use { out ->
            val init = resolved.hlsInitUrl
            if (init != null) {
                ctx.ensureActive()
                val bytes = fetchBytes(init) ?: throw ResolveException("Could not download the audio stream.")
                out.write(bytes)
                written += bytes.size
                done++
                onProgress(done.toFloat() / totalParts)
            }
            for (segment in resolved.hlsSegments) {
                ctx.ensureActive()
                val bytes = fetchBytes(segment) ?: throw ResolveException("Could not download part of the audio stream.")
                out.write(bytes)
                written += bytes.size
                if (written > MAX_BYTES) throw ResolveException("That file is too big to download.")
                done++
                onProgress(done.toFloat() / totalParts)
            }
        }
        if (written <= 0L) throw ResolveException("The download came back empty.")
        onProgress(1f)
    }

    fun fetchBytes(url: String, headers: Map<String, String> = mapOf("User-Agent" to BROWSER_UA)): ByteArray? {
        val conn = runCatching { open(url, "GET", headers) }.getOrNull() ?: return null
        return try {
            if (conn.responseCode !in 200..299) null else conn.inputStream.use { it.readBytes() }
        } catch (_: Throwable) {
            null
        } finally {
            conn.disconnect()
        }
    }

    // MARK: - HTTP

    private class PageText(val text: String, val finalUrl: String)

    private fun open(url: String, method: String, headers: Map<String, String>): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("Accept", "*/*")
        for ((key, value) in headers) conn.setRequestProperty(key, value)
        return conn
    }

    private fun httpText(
        url: String,
        method: String = "GET",
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): PageText {
        val conn = try {
            open(url, method, headers)
        } catch (_: Throwable) {
            throw ResolveException("Could not reach the server. Check your connection and try again.")
        }
        try {
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = try {
                conn.responseCode
            } catch (_: Throwable) {
                throw ResolveException("Could not reach the server. Check your connection and try again.")
            }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw ResolveException("The link could not be loaded (HTTP $code).")
            return PageText(text, conn.url?.toString() ?: url)
        } finally {
            conn.disconnect()
        }
    }
}
