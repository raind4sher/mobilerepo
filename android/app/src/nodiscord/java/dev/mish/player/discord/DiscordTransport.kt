package dev.mish.player.discord

import android.content.Context

/** No-op transport used when discord_partner_sdk.aar is not in the build. */
class DiscordTransport(@Suppress("UNUSED_PARAMETER") context: Context) {
    var onConnected: (() -> Unit)? = null
    var onFrame: ((String) -> Unit)? = null
    var onClosed: ((String) -> Unit)? = null

    fun connect(appId: Long) {
        onClosed?.invoke("Discord SDK not in this build")
    }

    fun send(frame: String): Boolean = false

    fun disconnect() = Unit

    companion object {
        const val isAvailable: Boolean = false
    }
}
