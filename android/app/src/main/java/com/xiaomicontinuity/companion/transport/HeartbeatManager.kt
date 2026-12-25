package com.xiaomicontinuity.companion.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import com.xiaomicontinuity.companion.notifications.NotificationForwardService
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 轻量级心跳与设备状态上报调度器（单例）：
 * - 仅在已配对且处于 Wi-Fi/VPN 网络时发送；断开 Wi-Fi 自动静默暂停，不消耗流量与电量。
 * - 在线周期 25 秒；失联时按 10s -> 60s -> 120s -> 300s 指数退避，单次建连超时 2.5 秒。
 * - 固定 20 槽滑动窗口统计 RTT 与丢包率，常态心跳不落盘写日志，内存占用恒定。
 */
object HeartbeatManager {

    private const val ONLINE_INTERVAL_MS = 25_000L
    private const val CONNECT_TIMEOUT_MS = 2_500
    private const val READ_TIMEOUT_MS = 2_500
    private const val WINDOW_SIZE = 20

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val seqCounter = AtomicInteger(0)
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var lastRttMs: Int? = null
    @Volatile
    private var consecutiveFailures: Int = 0
    @Volatile
    private var wasOnline: Boolean = false
    @Volatile
    private var lastActiveTransport: ActiveTransport? = null

    private val windowLock = Any()
    private val recentResults = ArrayDeque<Boolean>(WINDOW_SIZE)

    fun start(context: Context) {
        val appCtx = context.applicationContext
        if (!started.compareAndSet(false, true)) {
            triggerNow()
            return
        }

        registerNetworkCallback(appCtx)

        scope.launch {
            while (true) {
                val store = ConnectionStore(appCtx)
                val mode = store.transportMode()
                val canRun = when (mode) {
                    TransportMode.WIFI_ONLY -> DeviceStatusCollector.isLanReachableNetwork(appCtx)
                    // 蓝牙模式仅在物理与业务通道均已连接时发送心跳，绝不由心跳触发自动建连
                    TransportMode.BLUETOOTH_ONLY -> BluetoothRfcommClient.isConnected.value
                }
                val delayMs = if (!canRun) {
                    60_000L
                } else {
                    val outcome = sendHeartbeatOnce(appCtx)
                    nextDelayMillis(outcome)
                }

                withTimeoutOrNull(delayMs) {
                    wakeChannel.receive()
                }
            }
        }
    }

    /** 握手成功、App 回到前台或 Wi-Fi 重连时立即触发一次心跳并重置退避。 */
    fun triggerNow() {
        consecutiveFailures = 0
        wakeChannel.trySend(Unit)
    }

    private enum class Outcome {
        OK,
        SKIPPED,
        FAILED,
        UNAUTHORIZED
    }

    private fun nextDelayMillis(outcome: Outcome): Long {
        return when (outcome) {
            Outcome.OK -> ONLINE_INTERVAL_MS
            Outcome.SKIPPED -> 60_000L
            Outcome.UNAUTHORIZED -> 120_000L
            Outcome.FAILED -> when (consecutiveFailures) {
                1 -> 10_000L
                2 -> 60_000L
                3 -> 120_000L
                else -> 300_000L
            }
        }
    }

    private suspend fun sendHeartbeatOnce(context: Context): Outcome {
        val store = ConnectionStore(context)
        val token = store.activeAuthToken() ?: return Outcome.SKIPPED
        val targetLabel = store.lastConnected()?.label
            ?: store.lastBluetoothMac()?.label
            ?: return Outcome.SKIPPED

        val snapshot = DeviceStatusCollector.collect(context)
        val seq = seqCounter.incrementAndGet()
        val sentAt = System.currentTimeMillis()
        val reqId = java.util.UUID.randomUUID().toString()
        val effectiveNetwork = if (store.transportMode() == TransportMode.BLUETOOTH_ONLY) {
            "bluetooth"
        } else {
            snapshot.networkType
        }
        val request = Protocol.HeartbeatRequest(
            reqId = reqId,
            deviceId = store.deviceId(),
            authToken = token,
            fromDevice = DeviceStatusCollector.friendlyDeviceName(context),
            seq = seq,
            sentAtMillis = sentAt,
            batteryLevel = snapshot.batteryLevel,
            isCharging = snapshot.isCharging,
            bluetoothEnabled = snapshot.bluetoothEnabled,
            networkType = effectiveNetwork,
            lastRttMs = lastRttMs,
            packetLossRate = currentPacketLossRate(),
            notificationListenerBound = NotificationForwardService.listenerConnected.value
        )

        return try {
            val pair = TransportRouter.sendRequestAndAwaitReply(
                context = context,
                reqId = reqId,
                json = request.toJson(),
                timeoutMs = CONNECT_TIMEOUT_MS
            )
            if (pair == null) {
                recordSample(success = false)
                handleFailure(context, "Mac 未返回心跳应答")
                return Outcome.FAILED
            }

            val (activeTransport, line) = pair
            val resp = Protocol.HeartbeatResponse.fromJson(line)
            when (resp.status) {
                "ok" -> {
                    val rtt = (System.currentTimeMillis() - resp.echoSentAtMillis).coerceIn(0L, 9999L).toInt()
                    lastRttMs = rtt
                    recordSample(success = true)
                    consecutiveFailures = 0
                    if (!wasOnline) {
                        wasOnline = true
                        AppLogger.log(context, "Heartbeat", "与 $targetLabel 心跳已建立（${activeTransport.label} · RTT=${rtt}ms）")
                    } else if (lastActiveTransport != null && lastActiveTransport != activeTransport) {
                        AppLogger.log(
                            context,
                            "Heartbeat",
                            "与 $targetLabel 心跳通道已切换：${lastActiveTransport!!.label} -> ${activeTransport.label}（RTT=${rtt}ms）"
                        )
                    }
                    lastActiveTransport = activeTransport
                    resp.pendingClipboard?.let { clip ->
                        ClipboardSyncHelper.applyIncomingFromMac(context, clip)
                    }
                    Outcome.OK
                }
                "unauthorized" -> {
                    if (wasOnline) {
                        wasOnline = false
                        AppLogger.log(context, "Heartbeat", "心跳鉴权被拒绝，需重新配对")
                    }
                    store.clearAuthToken(BluetoothRfcommClient.connectedMacAddress.value)
                    if (activeTransport == ActiveTransport.BLUETOOTH) {
                        BluetoothRfcommClient.markAuthRejected(context, "心跳鉴权被拒绝，请重新配对")
                    }
                    Outcome.UNAUTHORIZED
                }
                else -> {
                    recordSample(success = false)
                    handleFailure(context, "心跳返回异常状态：${resp.status}")
                    Outcome.FAILED
                }
            }
        } catch (err: Exception) {
            recordSample(success = false)
            handleFailure(context, err.message ?: err.javaClass.simpleName)
            Outcome.FAILED
        }
    }

    private fun handleFailure(context: Context, reason: String) {
        consecutiveFailures++
        if (wasOnline && consecutiveFailures == 2) {
            wasOnline = false
            AppLogger.log(context, "Heartbeat", "心跳连续失败，进入离线退避模式（$reason）")
        }
    }

    private fun recordSample(success: Boolean) {
        synchronized(windowLock) {
            if (recentResults.size >= WINDOW_SIZE) {
                recentResults.removeFirst()
            }
            recentResults.addLast(success)
        }
    }

    private fun currentPacketLossRate(): Double? {
        synchronized(windowLock) {
            if (recentResults.isEmpty()) return null
            val failed = recentResults.count { !it }
            return failed.toDouble() / recentResults.size.toDouble()
        }
    }

    private fun registerNetworkCallback(context: Context) {
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    // 仅在局域网模式下确保反向指令服务存活并探测重连
                    if (ConnectionStore(context).transportMode() == TransportMode.WIFI_ONLY) {
                        CommandReceiver.start(context)
                        triggerNow()
                    }
                }
            })
        }
    }
}
