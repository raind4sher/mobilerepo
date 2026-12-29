package dev.mish.player.discord

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

/**
 * Finds a public image URL for Discord Rich Presence artwork.
 * Port of the iOS DiscordArtworkCache: upload the track's own art to an image host once
 * (cached by content hash), otherwise fall back to the iTunes Search API cover.
 */
object DiscordArtworkCache {
    private const val PREFS = "mish.discord.artCache.v1"
    private const val MAX_ENTRIES = 300

    /** Short description of how the last URL was found, shown in the About Discord log. */
    var lastDetail: String = ""
        private set

    private data class Entry(val url: String, val expiresAt: Long?)

    private var cache: MutableMap<String, Entry>? = null

    fun url(context: Context, artist: String, album: String, title: String, artwork: Bitmap?): String? {
        val entries = load(context)
        val steps = mutableListOf<String>()

        if (artwork != null) {
            val jpeg = prepare(artwork)
            if (jpeg != null) {
                val key = "art:" + sha256(jpeg)
                lookup(entries, key)?.let {
                    lastDetail = "cached $it"
                    return it
                }
                upload(jpeg, steps)?.let { uploaded ->
                    store(context, entries, key, uploaded, null)
                    lastDetail = steps.joinToString(", ") + " -> $uploaded"
                    return uploaded
                }
            } else {
                steps += "prep fail"
            }
        } else {
            steps += "no local art"
        }
        val fallback = itunes(context, entries, artist, album, title, steps)
        lastDetail = if (fallback != null) {
            steps.joinToString(", ") + " -> $fallback"
        } else {
            steps.joinToString(", ") + " -> none"
        }
        return fallback
    }

    private fun prepare(image: Bitmap): ByteArray? = runCatching {
        val side = 600
        val scale = maxOf(side.toFloat() / image.width, side.toFloat() / image.height)
        val w = (image.width * scale).toInt().coerceAtLeast(1)
        val h = (image.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(image, w, h, true)
        val x = (w - side) / 2
        val y = (h - side) / 2
        val square = if (w >= side && h >= side) Bitmap.createBitmap(scaled, x, y, side, side) else scaled
        val out = ByteArrayOutputStream()
        square.compress(Bitmap.CompressFormat.JPEG, 82, out)
        out.toByteArray()
    }.getOrNull()

    private fun multipart(fieldName: String, jpeg: ByteArray): Pair<String, ByteArray> {
        val boundary = "mish-" + UUID.randomUUID()
        val out = ByteArrayOutputStream()
        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$fieldName\"; filename=\"cover.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n".toByteArray())
        out.write(jpeg)
        out.write("\r\n--$boundary--\r\n".toByteArray())
        return boundary to out.toByteArray()
    }

    private fun postMultipart(endpoint: String, fieldName: String, jpeg: ByteArray): Pair<Int, String>? = runCatching {
        val (boundary, body) = multipart(fieldName, jpeg)
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("User-Agent", "Mish/1.0 (Android)")
        }
        conn.outputStream.use { it.write(body) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val reply = stream?.bufferedReader()?.use { it.readText() }?.trim() ?: ""
        conn.disconnect()
        code to reply
    }.getOrNull()

    /** Tries several public hosts because they go down or block some networks. */
    private fun upload(jpeg: ByteArray, steps: MutableList<String>): String? {
        // 1. catbox.moe (permanent). Needs both reqtype and fileToUpload fields.
        val catbox = runCatching {
            val boundary = "mish-" + UUID.randomUUID()
            val out = ByteArrayOutputStream()
            out.write("--$boundary\r\nContent-Disposition: form-data; name=\"reqtype\"\r\n\r\nfileupload\r\n".toByteArray())
            out.write("--$boundary\r\nContent-Disposition: form-data; name=\"fileToUpload\"; filename=\"cover.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n".toByteArray())
            out.write(jpeg)
            out.write("\r\n--$boundary--\r\n".toByteArray())
            val conn = (URL("https://catbox.moe/user/api.php").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12000
                readTimeout = 12000
                doOutput = true
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }
            conn.outputStream.use { it.write(out.toByteArray()) }
            val code = conn.responseCode
            val reply = conn.inputStream.bufferedReader().use { it.readText() }.trim()
            conn.disconnect()
            if (code == 200 && reply.startsWith("https://")) reply else null
        }.getOrNull()
        if (catbox != null) {
            steps += "catbox ok"
            return catbox
        }
        steps += "catbox fail"

        // 2. pomf2.lain.la (permanent)
        postMultipart("https://pomf2.lain.la/upload.php", "files[]", jpeg)?.let { (code, reply) ->
            val url = runCatching {
                JSONObject(reply).optJSONArray("files")?.optJSONObject(0)?.optString("url")
            }.getOrNull()
            if (code == 200 && !url.isNullOrEmpty() && url.startsWith("https://")) {
                steps += "pomf ok"
                return url
            }
            steps += "pomf bad"
        } ?: run { steps += "pomf err" }

        // 3. envs.sh (plain text URL, keeps files for a long time)
        postMultipart("https://envs.sh", "file", jpeg)?.let { (code, reply) ->
            if (code == 200 && reply.startsWith("https://") && !reply.contains(' ')) {
                steps += "envs ok"
                return reply
            }
            steps += "envs bad"
        } ?: run { steps += "envs err" }

        return null
    }

    private fun itunes(
        context: Context,
        entries: MutableMap<String, Entry>,
        artist: String,
        album: String,
        title: String,
        steps: MutableList<String>,
    ): String? {
        val hasAlbum = album.isNotEmpty() && album != "Unknown Album"
        val key = "itunes:${artist}|${album}|${title}".lowercase()
        lookup(entries, key)?.let {
            steps += "itunes cached"
            return it.ifEmpty { null }
        }

        var found = ""
        runCatching {
            val term = if (hasAlbum) "$artist $album" else "$artist $title"
            val entity = if (hasAlbum) "album" else "song"
            val url = URL("https://itunes.apple.com/search?term=${java.net.URLEncoder.encode(term, "UTF-8")}&entity=$entity&limit=5")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 15000
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val results = JSONObject(body).optJSONArray("results") ?: return@runCatching
            for (i in 0 until results.length()) {
                val r = results.optJSONObject(i) ?: continue
                val name = r.optString("artistName")
                val match = name.contains(artist, ignoreCase = true) || artist.contains(name, ignoreCase = true)
                val art = r.optString("artworkUrl100")
                if (match && art.isNotEmpty()) {
                    found = art.replace("100x100bb", "600x600bb")
                    break
                }
            }
        }
        steps += if (found.isEmpty()) "itunes miss" else "itunes ok"
        // remember misses for a day so we don't hammer the API
        val expires = if (found.isEmpty()) System.currentTimeMillis() + 86_400_000L else null
        store(context, entries, key, found, expires)
        return found.ifEmpty { null }
    }

    private fun lookup(entries: MutableMap<String, Entry>, key: String): String? {
        val e = entries[key] ?: return null
        if (e.expiresAt != null && e.expiresAt < System.currentTimeMillis()) {
            entries.remove(key)
            return null
        }
        return e.url
    }

    private fun store(context: Context, entries: MutableMap<String, Entry>, key: String, url: String, expiresAt: Long?) {
        entries[key] = Entry(url, expiresAt)
        if (entries.size > MAX_ENTRIES) {
            val oldest = entries.entries.sortedBy { it.value.expiresAt ?: Long.MAX_VALUE }.take(50).map { it.key }
            oldest.forEach { entries.remove(it) }
        }
        runCatching {
            val obj = JSONObject()
            for ((k, v) in entries) {
                obj.put(k, JSONObject().apply {
                    put("url", v.url)
                    if (v.expiresAt != null) put("expires", v.expiresAt) else put("expires", JSONObject.NULL)
                })
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("cache", obj.toString()).apply()
        }
    }

    private fun load(context: Context): MutableMap<String, Entry> {
        cache?.let { return it }
        val out = mutableMapOf<String, Entry>()
        runCatching {
            val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("cache", null) ?: return@runCatching
            val obj = JSONObject(raw)
            val now = System.currentTimeMillis()
            for (k in obj.keys()) {
                val o = obj.optJSONObject(k) ?: continue
                val expires = if (o.isNull("expires")) null else o.optLong("expires")
                if (expires != null && expires < now) continue
                out[k] = Entry(o.optString("url"), expires)
            }
        }
        cache = out
        return out
    }

    private fun sha256(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
