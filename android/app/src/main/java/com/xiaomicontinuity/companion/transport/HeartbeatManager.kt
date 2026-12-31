package com.xiaomicontinuity.companion.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import com.xiaomicontinuity.companion.discovery.UdpDiscovery
import com.xiaomicontinuity.companion.notifications.NotificationForwardService
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    private const val REDISCOVERY_WINDOW_MS = 1_500
    private const val REDISCOVERY_COOLDOWN_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val seqCounter = AtomicInteger(0)
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val pendingRediscovery = AtomicBoolean(false)
    private val skipCachedIpOnce = AtomicBoolean(false)

    @Volatile
    private var lastRttMs: Int? = null
    @Volatile
    private var consecutiveFailures: Int = 0
    @Volatile
    private var wasOnline: Boolean = false
    @Volatile
    private var lastActiveTransport: ActiveTransport? = null
    @Volatile
    private var lastRediscoveryAtMillis: Long = 0L

    private val _isWifiOnline = MutableStateFlow(false)
    val isWifiOnline: StateFlow<Boolean> = _isWifiOnline.asStateFlow()

    private val _activeWifiIp = MutableStateFlow<String?>(null)
    val activeWifiIp: StateFlow<String?> = _activeWifiIp.asStateFlow()

    private val _lastRttMsFlow = MutableStateFlow<Int?>(null)
    val lastRttMsFlow: StateFlow<Int?> = _lastRttMsFlow.asStateFlow()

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
                    markWifiOffline(appCtx, reason = "网络不可用或已切换传输模式")
                    60_000L
                } else {
                    val outcome = runHeartbeatCycle(appCtx, mode)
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

    /** 手动握手成功后立即同步唯一真相来源，避免首包心跳到达前 UI 闪烁。 */
    fun markWifiConnected(ipAddress: String) {
        if (ipAddress.isBlank()) return
        consecutiveFailures = 0
        wasOnline = true
        _activeWifiIp.value = ipAddress
        _isWifiOnline.value = true
        wakeChannel.trySend(Unit)
    }

    /**
     * 业务层（如测试消息）主动发送超时/失败时上报：
     * 1) 若失败目标正是当前活跃 IP，先立刻置离线；
     * 2) 排队一次跳过旧 IP 的 UDP 重发现，避免拿刚超时的旧 IP 再白等一轮心跳超时。
     */
    fun reportWifiSendFailure(context: Context, failedIp: String?) {
        val appCtx = context.applicationContext
        if (ConnectionStore(appCtx).transportMode() != TransportMode.WIFI_ONLY) return
        val currentActive = _activeWifiIp.value
        if (failedIp.isNullOrBlank() || currentActive == null || currentActive == failedIp) {
            markWifiOffline(appCtx, reason = "向 ${failedIp ?: "Mac"} 发送失败")
        }
        skipCachedIpOnce.set(true)
        pendingRediscovery.set(true)
        wakeChannel.trySend(Unit)
    }

    private fun markWifiOffline(context: Context, reason: String) {
        val wasWifiOnline = _isWifiOnline.value || wasOnline
        _isWifiOnline.value = false
        _activeWifiIp.value = null
        wasOnline = false
        consecutiveFailures = 0
        if (wasWifiOnline) {
            AppLogger.log(context, "Heartbeat", "局域网已离线（$reason）")
        }
    }

    /**
     * 单协程串行执行一轮心跳周期（离线判定与 UDP 重发现严格有序，不并发竞速）：
     * - 信号 A（切网 onAvailable / 业务发送失败）：跨网段或显式跳过旧 IP 时直接 UDP 重发现，否则先探一次旧 IP 再重发现；
     * - 信号 B（网络未断但 Mac 换 IP）：连续失败 2 次先完成离线判定，随后按 30s 冷却执行一次 UDP 重发现。
     */
    private suspend fun runHeartbeatCycle(context: Context, mode: TransportMode): Outcome {
        if (mode != TransportMode.WIFI_ONLY) {
            return sendHeartbeatOnce(context)
        }

        val shouldRediscoverNow = pendingRediscovery.getAndSet(false)
        val forceSkipCachedIp = skipCachedIpOnce.getAndSet(false)
        if (shouldRediscoverNow) {
            val savedIp = ConnectionStore(context).lastConnected()?.ipAddress
            val crossSubnet = isLikelyCrossSubnet(FileTransferManager.getLocalIpv4Address(), savedIp)
            if (forceSkipCachedIp || crossSubnet) {
                val rediscovered = tryRediscoverSameMac(context, ignoreCooldown = true)
                if (rediscovered) return Outcome.OK
                markWifiOffline(context, reason = "切换局域网后未发现已配对 Mac")
                return Outcome.FAILED
            }
            val firstTry = sendHeartbeatOnce(context)
            if (firstTry == Outcome.OK || firstTry == Outcome.UNAUTHORIZED || firstTry == Outcome.SKIPPED) {
                return firstTry
            }
            val rediscovered = tryRediscoverSameMac(context, ignoreCooldown = true)
            if (rediscovered) return Outcome.OK
            return firstTry
        }

        val outcome = sendHeartbeatOnce(context)
        if (outcome == Outcome.FAILED && consecutiveFailures >= 2) {
            // 信号 B：先完成离线判定，再顺序尝试重发现（30s 冷却）
            if (tryRediscoverSameMac(context, ignoreCooldown = false)) {
                return Outcome.OK
            }
        }
        return outcome
    }

    private suspend fun tryRediscoverSameMac(context: Context, ignoreCooldown: Boolean): Boolean {
        val store = ConnectionStore(context)
        if (store.transportMode() != TransportMode.WIFI_ONLY) return false
        val saved = store.lastConnected() ?: return false
        val token = store.activeAuthToken() ?: return false
        if (!DeviceStatusCollector.isLanReachableNetwork(context)) return false

        val now = System.currentTimeMillis()
        if (!ignoreCooldown && now - lastRediscoveryAtMillis < REDISCOVERY_COOLDOWN_MS) {
            return false
        }
        lastRediscoveryAtMillis = now

        val discovered = UdpDiscovery().discoverAll(windowMillis = REDISCOVERY_WINDOW_MS)
        val matched = discovered.firstOrNull { mac ->
            mac.label.equals(saved.label, ignoreCase = true)
        } ?: return false

        val newIp = matched.address.hostAddress?.takeIf { it.isNotBlank() } ?: return false
        val verifyOutcome = sendHeartbeatOnce(context, overrideWifiIp = newIp)
        if (verifyOutcome == Outcome.OK) {
            if (newIp != saved.ipAddress) {
                store.remember(ipAddress = newIp, label = matched.label, authToken = token)
                AppLogger.log(context, "Heartbeat", "局域网自动重发现成功：${matched.label} IP 已更新 ${saved.ipAddress} -> $newIp")
            }
            _activeWifiIp.value = newIp
            return true
        }
        return false
    }

    private fun isLikelyCrossSubnet(localIp: String?, targetIp: String?): Boolean {
        if (localIp.isNullOrBlank() || targetIp.isNullOrBlank()) return false
        // Tailscale 100.64.0.0/10 允许跨局域网直连，不视为跨网段失效
        if (targetIp.startsWith("100.") || localIp.startsWith("100.")) return false
        val localParts = localIp.split(".")
        val targetParts = targetIp.split(".")
        if (localParts.size != 4 || targetParts.size != 4) return false
        return localParts[0] != targetParts[0] ||
            localParts[1] != targetParts[1] ||
            localParts[2] != targetParts[2]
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

    private suspend fun sendHeartbeatOnce(
        context: Context,
        overrideWifiIp: String? = null
    ): Outcome {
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
                timeoutMs = CONNECT_TIMEOUT_MS,
                overrideWifiIp = overrideWifiIp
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
                    _lastRttMsFlow.value = rtt
                    val isLanOk = (activeTransport == ActiveTransport.WIFI || activeTransport == ActiveTransport.TAILSCALE)
                    _isWifiOnline.value = isLanOk
                    _activeWifiIp.value = if (isLanOk) {
                        overrideWifiIp ?: store.lastConnected()?.ipAddress
                    } else {
                        null
                    }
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
                    _isWifiOnline.value = false
                    _activeWifiIp.value = null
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
        if (consecutiveFailures >= 2) {
            _isWifiOnline.value = false
            _activeWifiIp.value = null
        }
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
                    // 仅在局域网模式下确保反向指令服务存活并排队重发现/探测重连
                    if (ConnectionStore(context).transportMode() == TransportMode.WIFI_ONLY) {
                        CommandReceiver.start(context)
                        pendingRediscovery.set(true)
                        triggerNow()
                    }
                }

                override fun onLost(network: Network) {
                    if (ConnectionStore(context).transportMode() == TransportMode.WIFI_ONLY) {
                        markWifiOffline(context, reason = "Wi-Fi 已断开或正在切换")
                    }
                }
            })
        }
    }
}
