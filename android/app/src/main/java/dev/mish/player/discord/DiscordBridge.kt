package dev.mish.player.discord

import android.content.Context
import android.os.Process
import android.util.Log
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

    fun start(context: Context) {
        if (started) return
        if (!DiscordTransport.isAvailable) {
            Log.i(TAG, "Discord SDK not in this build (AAR missing); skipping")
            return
        }
        signedOut = false
        pendingPresence = null
        val t = DiscordTransport(context)
        transport = t
        t.onConnected = {
            // Discord RPC handshake frame.
            t.send(JSONObject().apply {
                put("v", 1)
                put("client_id", APP_ID.toString())
                put("encoding", "json")
            }.toString())
        }
        t.onFrame = { frame -> handleFrame(t, frame) }
        t.onClosed = { reason ->
            Log.i(TAG, "Discord connection closed: $reason")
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
    }

    fun clear() {
        pendingPresence = null
        val t = transport ?: return
        if (!ready) return
        sendActivity(t, null)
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
            // 2 = Listening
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
        if (ready) sendActivity(t, activity) else pendingPresence = frame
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
        t.send(frame.toString())
    }

    private fun handleFrame(t: DiscordTransport, frame: String) {
        val json = runCatching { JSONObject(frame) }.getOrNull() ?: return
        when (json.optInt("op", -1)) {
            3 -> t.send(JSONObject().put("op", 4).toString()) // PING -> PONG
            1 -> {
                val evt = json.optString("evt")
                if (evt == "READY") {
                    ready = true
                    val pending = pendingPresence
                    pendingPresence = null
                    if (pending != null) {
                        runCatching {
                            val args = pending.optJSONObject("args")
                            sendActivity(t, args?.optJSONObject("activity"))
                        }
                    }
                } else if (evt == "ERROR") {
                    Log.w(TAG, "Discord RPC error: ${json.optJSONObject("data")}")
                }
            }
        }
    }
}
