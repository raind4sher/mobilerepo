package dev.mish.player.discord

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import com.discord.socialsdk.rpc.IDiscordRpcCallback
import com.discord.socialsdk.rpc.IDiscordRpcConnection
import com.discord.socialsdk.rpc.IDiscordRpcService

/**
 * Talks to the Discord Android app's RPC service through the binders that ship
 * inside discord_partner_sdk.aar. Frames are the same JSON frames the SDK's
 * native client sends.
 */
class DiscordTransport(context: Context) {
    private val context = context.applicationContext
    private var bound = false
    private var pendingAppId = 0L
    private var connection: IDiscordRpcConnection? = null

    var onConnected: (() -> Unit)? = null
    var onFrame: ((String) -> Unit)? = null
    var onClosed: ((String) -> Unit)? = null

    private val callback = object : IDiscordRpcCallback.Stub() {
        override fun onFrame(frame: String) {
            this@DiscordTransport.onFrame?.invoke(frame)
        }

        override fun onClose(code: Int, message: String) {
            onClosed?.invoke(message.ifBlank { "closed ($code)" })
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null) {
                onClosed?.invoke("no binder")
                return
            }
            val service = IDiscordRpcService.Stub.asInterface(binder)
            val conn = runCatching {
                // version "1" is what the SDK's own DiscordRpcClient sends.
                service.connect(pendingAppId, "1", callback)
            }.getOrNull()
            if (conn == null) {
                onClosed?.invoke("handshake rejected")
                return
            }
            connection = conn
            onConnected?.invoke()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            connection = null
            onClosed?.invoke("service disconnected")
        }
    }

    fun connect(appId: Long) {
        if (bound) return
        pendingAppId = appId
        val intent = Intent(RPC_ACTION).setPackage(DISCORD_PACKAGE)
        val resolved = runCatching { context.packageManager.resolveService(intent, 0) }.getOrNull()
        if (resolved == null) {
            onClosed?.invoke("Discord app not installed")
            return
        }
        bound = runCatching { context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        if (!bound) onClosed?.invoke("bindService returned false")
    }

    fun send(frame: String): Boolean {
        val conn = connection ?: return false
        return runCatching {
            conn.sendFrame(frame)
            true
        }.getOrElse {
            Log.w("MishDiscord", "sendFrame failed", it)
            false
        }
    }

    fun disconnect() {
        runCatching { connection?.disconnect() }
        if (bound) runCatching { context.unbindService(serviceConnection) }
        bound = false
        connection = null
    }

    companion object {
        const val isAvailable: Boolean = true
        private const val RPC_ACTION = "com.discord.socialsdk.rpc.IDiscordRpcService"
        private const val DISCORD_PACKAGE = "com.discord"
    }
}
