package dev.mish.player.discord

import android.content.Context
import android.os.Process
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.util.UUID

/**
 * Discord Rich Presence bridge, ported from the iOS DiscordBridge.
 *
 * Uses the RPC binders inside discord_partner_sdk.aar to talk to the Discord Android app.
 * On Android, Rich Presence needs no login: it works when the Discord app is installed
 * and signed in. If the AAR is missing the transport is a no-op and the app builds normally.
 */
object DiscordBridge {
    const val APP_ID = 1526800456377040896L
    private const val TAG = "MishDiscord"

    var status by mutableStateOf("Off")
        private set
    var logText by mutableStateOf("")
        private set

    private val lines = mutableListOf<String>()
    private var transport: DiscordTransport? = null
    private var started = false
    private var ready = false
    private var signedOut = false
    private var pendingPresence: JSONObject? = null

    /** True when the Discord SDK is included in this build. */
    val isAvailable: Boolean
        get() = DiscordTransport.isAvailable

    val isReady: Boolean
        get() = started && ready && !signedOut

    private fun log(msg: String) {
        Log.i(TAG, msg)
        synchronized(lines) {
            val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            lines.add("$ts $msg")
            while (lines.size > 10) lines.removeAt(0)
            logText = lines.joinToString("\n")
        }
    }

    /** Adds a line to the Discord log shown on the About tab. */
    fun note(msg: String) {
        log(msg)
    }

    fun start(context: Context) {
        if (started) return
        if (!DiscordTransport.isAvailable) {
            status = "Not in this build"
            log("Discord SDK not in this build (AAR missing)")
            return
        }
        signedOut = false
        ready = false
        pendingPresence = null
        status = "Connecting"
        log("Start appId=$APP_ID")
        val t = DiscordTransport(context)
        transport = t
        t.onConnected = {
            status = "Connected, handshake"
            log("RPC service connected, sending handshake")
            // Discord RPC handshake frame.
            t.send(JSONObject().apply {
                put("v", 1)
                put("client_id", APP_ID.toString())
                put("encoding", "json")
            }.toString())
        }
        t.onFrame = { frame -> handleFrame(t, frame) }
        t.onClosed = { reason ->
            log("Connection closed: $reason")
            status = "Closed: $reason"
            ready = false
        }
        started = true
        t.connect(APP_ID)
    }

    fun tick() {
        // Frames arrive through the transport callback; nothing to pump.
    }

    fun signOut(context: Context) {
        clear()
        runCatching { transport?.disconnect() }
        transport = null
        signedOut = true
        ready = false
        started = false
        pendingPresence = null
        status = "Off"
        log("Disconnected")
    }

    fun clear() {
        pendingPresence = null
        val t = transport ?: return
        if (!ready) return
        sendActivity(t, null)
        log("Presence cleared")
    }

    fun nowPlaying(
        context: Context,
        title: String,
        artist: String,
        album: String,
        artworkUrl: String?,
        startMs: Long,
        endMs: Long,
    ) {
        val t = transport ?: return
        if (!isReady) return
        val activity = JSONObject().apply {
            // 2 = Listening. The RPC path needs the app name in the activity,
            // otherwise Discord shows the generic "Game" label.
            put("name", "mish")
            put("type", 2)
            put("details", title)
            put("state", artist)
            put("timestamps", JSONObject().apply {
                put("start", startMs)
                put("end", endMs)
            })
            put("instance", false)
            val assets = JSONObject()
            if (!artworkUrl.isNullOrEmpty()) assets.put("large_image", artworkUrl)
            if (album.isNotEmpty() && album != "Unknown Album") assets.put("large_text", album)
            if (assets.length() > 0) put("assets", assets)
        }
        val frame = JSONObject().apply {
            put("cmd", "SET_ACTIVITY")
            put("args", JSONObject().apply {
                put("pid", Process.myPid())
                put("activity", activity)
            })
            put("nonce", UUID.randomUUID().toString())
        }
        if (ready) {
            sendActivity(t, activity)
            log("Presence: $title - $artist")
        } else {
            pendingPresence = frame
            log("Presence queued (not ready yet)")
        }
    }

    private fun sendActivity(t: DiscordTransport, activity: JSONObject?) {
        val args = JSONObject().apply {
            put("pid", Process.myPid())
            if (activity != null) put("activity", activity)
        }
        val frame = JSONObject().apply {
            put("cmd", "SET_ACTIVITY")
            put("args", args)
            put("nonce", UUID.randomUUID().toString())
        }
        val sent = t.send(frame.toString())
        if (!sent) log("sendFrame failed (not connected?)")
    }

    private fun handleFrame(t: DiscordTransport, frame: String) {
        log("Recv: ${frame.take(160)}")
        val json = runCatching { JSONObject(frame) }.getOrNull() ?: return
        when (json.optInt("op", -1)) {
            3 -> t.send(JSONObject().put("op", 4).toString()) // PING -> PONG
        }
        val evt = json.optString("evt")
        if (evt == "READY") {
            ready = true
            status = "Ready"
            log("Ready")
            val pending = pendingPresence
            pendingPresence = null
            if (pending != null) {
                val args = pending.optJSONObject("args")
                sendActivity(t, args?.optJSONObject("activity"))
            }
        } else if (evt == "ERROR") {
            log("RPC error: ${json.optJSONObject("data")}")
        }
    }
}
