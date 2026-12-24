package com.xiaomicontinuity.companion.transport

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import com.xiaomicontinuity.companion.notifications.NotificationForwardService
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android 端反向指令接收服务（TCP 38902）：
 * 接收来自已信任 Mac 的剪贴板同步与来电挂断/接听指令。
 */
object CommandReceiver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)

    fun start(context: Context) {
        val appCtx = context.applicationContext
        if (!started.compareAndSet(false, true)) return

        scope.launch {
            var retryDelayMs = 2_000L
            while (true) {
                try {
                    ServerSocket().use { server ->
                        server.reuseAddress = true
                        server.bind(InetSocketAddress(Protocol.COMMAND_PORT))
                        retryDelayMs = 2_000L
                        AppLogger.log(appCtx, "CmdRecv", "反向指令服务已在 TCP ${Protocol.COMMAND_PORT} 监听")
                        while (true) {
                            val client = server.accept()
                            scope.launch {
                                handleClient(appCtx, client)
                            }
                        }
                    }
                } catch (err: Exception) {
                    AppLogger.log(appCtx, "CmdRecv", "反向指令服务异常，将在 ${retryDelayMs / 1000}s 后自动重试", err)
                    delay(retryDelayMs)
                    retryDelayMs = (retryDelayMs * 2).coerceAtMost(10_000L)
                }
            }
        }
    }

    private fun handleClient(context: Context, socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                val line = reader.readLine()?.trim()
                if (line.isNullOrEmpty()) return

                val store = ConnectionStore(context)
                val expectedToken = store.lastConnected()?.authToken
                val incomingToken = runCatching { JSONObject(line).optString("authToken", "") }.getOrDefault("")
                if (expectedToken.isNullOrBlank() || incomingToken != expectedToken) {
                    writeAck(s, Protocol.CommandAck(status = "unauthorized", message = "鉴权失败，请重新配对"))
                    return
                }

                when (Protocol.peekType(line)) {
                    Protocol.TYPE_CLIPBOARD_SYNC -> {
                        val msg = Protocol.ClipboardSyncMessage.fromJson(line)
                        ClipboardSyncHelper.applyIncomingFromMac(context, msg)
                        writeAck(s, Protocol.CommandAck(status = "ok"))
                    }
                    Protocol.TYPE_CALL_ACTION -> {
                        val req = Protocol.CallActionRequest.fromJson(line)
                        val ack = executeCallAction(context, req.action)
                        writeAck(s, ack)
                    }
                    else -> {
                        writeAck(s, Protocol.CommandAck(status = "error", message = "不支持的指令类型"))
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun executeCallAction(context: Context, action: String): Protocol.CommandAck {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ANSWER_PHONE_CALLS
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            if (telecom != null) {
                val telecomSucceeded = runCatching {
                    when (action) {
                        "reject" -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && telecom.endCall()
                        "accept" -> {
                            telecom.acceptRingingCall()
                            true
                        }
                        else -> false
                    }
                }.getOrDefault(false)
                if (telecomSucceeded) {
                    AppLogger.log(context, "CallCtrl", "已通过 TelecomManager 执行来电指令 action=$action")
                    return Protocol.CommandAck("ok")
                }
            }
        }

        // 双保险兜底：直接触发系统来电通知自带的挂断/接听按钮（无需 ANSWER_PHONE_CALLS 权限）
        if (NotificationForwardService.triggerCachedCallAction(action)) {
            AppLogger.log(context, "CallCtrl", "已通过来电通知动作兜底执行 action=$action")
            return Protocol.CommandAck("ok")
        }

        return if (!granted) {
            Protocol.CommandAck(status = "error", message = "手机尚未授予「来电提醒与挂断」权限，请在手机设置页开启")
        } else {
            Protocol.CommandAck(status = "error", message = "当前无响铃来电或系统拒绝执行该操作")
        }
    }

    private fun writeAck(socket: Socket, ack: Protocol.CommandAck) {
        runCatching {
            val out = socket.getOutputStream()
            out.write((ack.toJson() + "\n").toByteArray(Charsets.UTF_8))
            out.flush()
        }
    }
}
