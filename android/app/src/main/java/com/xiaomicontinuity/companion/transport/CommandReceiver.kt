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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

/**
 * Android 端反向指令接收服务（TCP 38902）：
 * 接收来自已信任 Mac 的剪贴板同步与来电挂断/接听指令。
 */
object CommandReceiver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleLock = Any()
    private val generation = AtomicLong(0L)
    @Volatile
    private var acceptJob: Job? = null
    @Volatile
    private var activeServer: ServerSocket? = null

    fun start(context: Context) {
        val appCtx = context.applicationContext
        if (ConnectionStore(appCtx).transportMode() != TransportMode.WIFI_ONLY) {
            stop()
            return
        }
        synchronized(lifecycleLock) {
            if (acceptJob?.isActive == true) return
            val myGen = generation.incrementAndGet()
            val prevJob = acceptJob
            acceptJob = scope.launch {
                // 等待旧监听协程彻底释放 TCP 端口后再 bind，避免切模式瞬间触发 EADDRINUSE
                runCatching { prevJob?.join() }
                var retryDelayMs = 2_000L
                while (isActive && generation.get() == myGen) {
                    if (ConnectionStore(appCtx).transportMode() != TransportMode.WIFI_ONLY) {
                        break
                    }
                    try {
                        ServerSocket().use { server ->
                            synchronized(lifecycleLock) {
                                if (generation.get() != myGen) return@use
                                activeServer = server
                            }
                            server.reuseAddress = true
                            server.bind(InetSocketAddress(Protocol.COMMAND_PORT))
                            retryDelayMs = 2_000L
                            AppLogger.log(appCtx, "CmdRecv", "反向指令服务已在 TCP ${Protocol.COMMAND_PORT} 监听")
                            while (isActive && generation.get() == myGen) {
                                val client = server.accept()
                                scope.launch {
                                    handleClient(appCtx, client)
                                }
                            }
                        }
                    } catch (err: Exception) {
                        if (generation.get() != myGen || !isActive) break
                        AppLogger.log(appCtx, "CmdRecv", "反向指令服务异常，将在 ${retryDelayMs / 1000}s 后自动重试", err)
                        delay(retryDelayMs)
                        retryDelayMs = (retryDelayMs * 2).coerceAtMost(10_000L)
                    } finally {
                        synchronized(lifecycleLock) {
                            if (generation.get() == myGen) {
                                activeServer = null
                            }
                        }
                    }
                }
            }
        }
    }

    fun stop() {
        synchronized(lifecycleLock) {
            generation.incrementAndGet()
            runCatching { activeServer?.close() }
            activeServer = null
            acceptJob?.cancel()
        }
    }

    private fun handleClient(context: Context, socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                val line = reader.readLine()?.trim()
                if (line.isNullOrEmpty()) return
                val ack = CommandExecutor.handleIncomingJson(context, line)
                writeAck(s, ack)
            }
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
