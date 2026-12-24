package com.xiaomicontinuity.companion.transport

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest

/**
 * 双向剪贴板同步工具（带 SHA-256 去重防回环）。
 */
object ClipboardSyncHelper {

    private const val MAX_TEXT_BYTES = 64 * 1024
    private const val TIMEOUT_MS = 3_000

    @Volatile
    private var lastSyncedHash: String? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    fun applyIncomingFromMac(context: Context, msg: Protocol.ClipboardSyncMessage) {
        val text = msg.text
        if (text.isEmpty() || text.toByteArray(Charsets.UTF_8).size > MAX_TEXT_BYTES) return
        val hash = msg.contentHash.ifBlank { sha256Hex(text) }
        if (lastSyncedHash == hash) return
        lastSyncedHash = hash

        val appCtx = context.applicationContext
        mainHandler.post {
            runCatching {
                val cm = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Mac 剪贴板", text))
                AppLogger.log(appCtx, "Clipboard", "已接收来自 ${msg.fromDevice} 的剪贴板（${text.length} 字）")
            }
        }
    }

    fun readCurrentClipboardText(context: Context): String? {
        return runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runCatching null
            if (!cm.hasPrimaryClip()) return@runCatching null
            val item = cm.primaryClip?.getItemAt(0) ?: return@runCatching null
            item.coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    suspend fun pushTextToMac(
        context: Context,
        text: String,
        force: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val appCtx = context.applicationContext
            if (text.isBlank()) error("剪贴板内容为空")
            if (text.toByteArray(Charsets.UTF_8).size > MAX_TEXT_BYTES) {
                error("剪贴板文本超过 64 KB 限制")
            }
            val hash = sha256Hex(text)
            if (!force && lastSyncedHash == hash) {
                return@runCatching
            }

            val store = ConnectionStore(appCtx)
            val target = store.lastConnected() ?: error("尚未连接 Mac")
            val token = target.authToken?.takeIf { it.isNotBlank() } ?: error("缺少配对凭证，请重新连接 Mac")

            val payload = Protocol.ClipboardSyncMessage(
                deviceId = store.deviceId(),
                authToken = token,
                fromDevice = DeviceStatusCollector.friendlyDeviceName(appCtx),
                origin = "android",
                contentHash = hash,
                text = text,
                sentAtMillis = System.currentTimeMillis()
            )

            Socket().use { socket ->
                socket.connect(InetSocketAddress(target.ipAddress, Protocol.MESSAGE_PORT), TIMEOUT_MS)
                socket.soTimeout = TIMEOUT_MS
                val out = socket.getOutputStream()
                out.write((payload.toJson() + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
            }

            lastSyncedHash = hash
            AppLogger.log(appCtx, "Clipboard", "已同步剪贴板到 ${target.label}（${text.length} 字）")
        }
    }

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
