package com.xiaomicontinuity.companion.transport

import android.content.Context
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

/**
 * 统一上行消息路由器（TCP 38900 与经典蓝牙 RFCOMM 共用出口）：
 * 所有业务模块（通知、短信、来电、剪贴板、心跳）统一调用此处，自动按用户连接模式选路。
 */
object TransportRouter {

    fun currentActiveTransport(context: Context): ActiveTransport {
        val store = ConnectionStore(context)
        return when (store.transportMode()) {
            TransportMode.BLUETOOTH_ONLY ->
                if (BluetoothRfcommClient.isConnected.value) ActiveTransport.BLUETOOTH else ActiveTransport.NONE
            TransportMode.WIFI_ONLY -> {
                if (store.lastConnected() == null) return ActiveTransport.NONE
                val net = DeviceStatusCollector.collect(context).networkType
                when (net) {
                    "tailscale" -> ActiveTransport.TAILSCALE
                    "wifi" -> ActiveTransport.WIFI
                    else -> ActiveTransport.NONE
                }
            }
        }
    }

    /**
     * 发送单向 JSON 消息（通知、短信、来电事件、剪贴板、测试消息）。
     * 严格按两档模式隔离：
     * - BLUETOOTH_ONLY：仅走蓝牙 RFCOMM
     * - WIFI_ONLY：仅走 TCP 38900
     */
    suspend fun sendOneWayJson(
        context: Context,
        json: String,
        timeoutMs: Int = 3_000
    ): Result<ActiveTransport> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val store = ConnectionStore(appCtx)
        val mode = store.transportMode()

        if (mode == TransportMode.BLUETOOTH_ONLY) {
            // 经典蓝牙作为显式长连接：后台通知/剪贴板只复用已建立的蓝牙通道，绝不偷偷发起配对或建连
            if (BluetoothRfcommClient.isConnected.value && BluetoothRfcommClient.sendJsonFireAndForget(json)) {
                return@withContext Result.success(ActiveTransport.BLUETOOTH)
            }
            return@withContext Result.failure(IllegalStateException("蓝牙未连接到 Mac，请先在首页选择并连接已配对的 Mac"))
        }

        val target = store.lastConnected()
        if (target == null || target.ipAddress.isBlank()) {
            return@withContext Result.failure(IllegalStateException("尚未连接局域网 Mac"))
        }

        val tcpResult = runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(target.ipAddress, Protocol.MESSAGE_PORT), timeoutMs)
                socket.soTimeout = timeoutMs
                val out = socket.getOutputStream()
                out.write((json + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
            }
        }
        if (tcpResult.isSuccess) {
            val netType = DeviceStatusCollector.collect(appCtx).networkType
            val active = if (netType == "tailscale") ActiveTransport.TAILSCALE else ActiveTransport.WIFI
            return@withContext Result.success(active)
        }
        Result.failure(tcpResult.exceptionOrNull() ?: IllegalStateException("局域网发送失败"))
    }

    /**
     * 发送需要回包的 JSON 请求（如心跳）：严格按当前模式走 TCP 或蓝牙 RFCOMM。
     */
    suspend fun sendRequestAndAwaitReply(
        context: Context,
        reqId: String,
        json: String,
        timeoutMs: Int = 2_500,
        overrideWifiIp: String? = null
    ): Pair<ActiveTransport, String>? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val store = ConnectionStore(appCtx)
        val mode = store.transportMode()

        if (mode == TransportMode.BLUETOOTH_ONLY) {
            // 心跳只在蓝牙已连接时发送，绝不触发自动建连或伪造配对请求
            if (BluetoothRfcommClient.isConnected.value) {
                val reply = BluetoothRfcommClient.sendJsonAndAwait(reqId, json, (timeoutMs + 1500).toLong())
                if (!reply.isNullOrBlank()) return@withContext (ActiveTransport.BLUETOOTH to reply)
            }
            return@withContext null
        }

        val targetIp = overrideWifiIp?.takeIf { it.isNotBlank() }
            ?: store.lastConnected()?.ipAddress?.takeIf { it.isNotBlank() }
            ?: return@withContext null
        if (!DeviceStatusCollector.isLanReachableNetwork(appCtx)) {
            return@withContext null
        }
        val tcpReply = runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(targetIp, Protocol.MESSAGE_PORT), timeoutMs)
                socket.soTimeout = timeoutMs
                val out = socket.getOutputStream()
                out.write((json + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8)).readLine()
            }
        }.getOrNull()
        if (!tcpReply.isNullOrBlank()) {
            val netType = DeviceStatusCollector.collect(appCtx).networkType
            val active = if (netType == "tailscale") ActiveTransport.TAILSCALE else ActiveTransport.WIFI
            return@withContext (active to tcpReply)
        }
        null
    }

    /**
     * 通过经典蓝牙 RFCOMM 发起首次配对或已信任 Token 秒连握手。
     * 使用 BluetoothRfcommClient.withConnectLock 串行化，防止后台自动重连、心跳与手动点击并发打架。
     */
    suspend fun handshakeViaBluetooth(
        context: Context,
        macAddress: String,
        macLabel: String,
        pairingCode: String,
        isUserInitiated: Boolean = true
    ): Result<Protocol.HandshakeResponse> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        if (!isUserInitiated && BluetoothRfcommClient.isConnecting()) {
            return@withContext Result.failure(IllegalStateException("蓝牙正在连接中，跳过重复后台重连"))
        }
        BluetoothRfcommClient.withConnectLock(cancelReconnect = isUserInitiated) {
            runCatching {
                val store = ConnectionStore(appCtx)
                val existingToken = store.tokenForBluetooth(macAddress) ?: store.activeAuthToken()
                if (!isUserInitiated && existingToken.isNullOrBlank()) {
                    error("无有效信任令牌，跳过后台自动蓝牙重连")
                }

                BluetoothRfcommClient.appendDiag(
                    appCtx,
                    "触发来源：${if (isUserInitiated) "用户手动点击蓝牙直连" else "断线自动免密重连"}"
                )
                if (isUserInitiated) {
                    BluetoothRfcommClient.updateConnectStage(
                        active = true,
                        progress = 0.22f,
                        label = "检查系统蓝牙配对状态…",
                        targetName = macLabel
                    )
                }

                var connectedSessionId: Long? = null
                try {
                    val bondRes = BluetoothRfcommClient.ensureBonded(appCtx, macAddress)
                    if (bondRes.isFailure) {
                        throw bondRes.exceptionOrNull() ?: IllegalStateException("系统蓝牙配对未完成")
                    }

                    val connectRes = BluetoothRfcommClient.connect(appCtx, macAddress, macLabel)
                    if (connectRes.isFailure) {
                        throw connectRes.exceptionOrNull() ?: IllegalStateException("蓝牙连接失败")
                    }
                    connectedSessionId = BluetoothRfcommClient.currentSessionId()

                    val reqId = UUID.randomUUID().toString()
                    val req = Protocol.HandshakeRequest(
                        reqId = reqId,
                        deviceId = store.deviceId(),
                        phoneName = DeviceStatusCollector.friendlyDeviceName(appCtx),
                        phoneIp = "bluetooth",
                        filePort = Protocol.FILE_PORT,
                        protocolVersion = Protocol.PROTOCOL_VERSION,
                        pairingCode = pairingCode,
                        authToken = existingToken
                    )

                    // 首次配对需等待 Mac 端弹窗确认，超时放宽到 35 秒
                    val reqJson = req.toJson()
                    if (isUserInitiated) {
                        BluetoothRfcommClient.updateConnectStage(
                            active = true,
                            progress = 0.85f,
                            label = "等待 Mac 确认业务握手…",
                            targetName = macLabel
                        )
                    }
                    BluetoothRfcommClient.appendDiag(
                        appCtx,
                        "4/5 发送握手帧 reqId=${reqId.take(8)} len=${reqJson.toByteArray(Charsets.UTF_8).size}B hasToken=${!existingToken.isNullOrBlank()}，等待 Mac 回包…"
                    )
                    val hsStartMs = System.currentTimeMillis()
                    val rawReply = BluetoothRfcommClient.sendJsonAndAwait(reqId, reqJson, 35_000L)
                        ?: run {
                            val costMs = System.currentTimeMillis() - hsStartMs
                            BluetoothRfcommClient.appendDiag(appCtx, "5/5 等待 Mac 握手回包超时（${costMs}ms）")
                            // 关键修复：超时必须清理物理 Socket，绝不能让 UI 残留假“已连接”状态。
                            BluetoothRfcommClient.markHandshakeFailed(
                                appCtx,
                                "等待 Mac 端蓝牙握手确认超时",
                                expectedSessionId = connectedSessionId
                            )
                            error("等待 Mac 端蓝牙握手确认超时，请确认 Mac 端已打开 MacToAndroid 且蓝牙服务就绪")
                        }

                    val hsCostMs = System.currentTimeMillis() - hsStartMs
                    val resp = Protocol.HandshakeResponse.fromJson(rawReply)
                    BluetoothRfcommClient.appendDiag(appCtx, "5/5 收到握手回包（${hsCostMs}ms）status=${resp.status} mac=${resp.macName}")
                    if (resp.status == "ok") {
                        val finalToken = resp.authToken ?: existingToken
                        val resolvedMacName = resp.macName.ifBlank { macLabel }
                        store.rememberBluetooth(macAddress, resolvedMacName, finalToken)
                        if (isUserInitiated) {
                            BluetoothRfcommClient.updateConnectStage(
                                active = true,
                                progress = 1.0f,
                                label = "5/5 蓝牙握手成功",
                                targetName = resolvedMacName
                            )
                            // 让流光圆环完整跑满 100% 再触发 100→50→56→49→50 落差回弹
                            delay(520L)
                        }
                        // 关键修复：只有握手确认成功后，才正式标记为已连接、启动前台保活。
                        BluetoothRfcommClient.markHandshakeConfirmed(appCtx, resolvedMacName)
                        BluetoothRfcommClient.resetConnectStage()
                        AppLogger.log(appCtx, "BtHandshake", "蓝牙握手成功 -> ${resp.macName} ($macAddress)")
                    } else {
                        // 被 Mac 拒绝时清理失效令牌并停止自动重连，等待用户手动重新发起配对
                        store.clearAuthToken(macAddress)
                        BluetoothRfcommClient.resetConnectStage()
                        BluetoothRfcommClient.markAuthRejected(
                            appCtx,
                            resp.reason ?: "Mac 端拒绝了蓝牙连接请求",
                            expectedSessionId = connectedSessionId
                        )
                        error(resp.reason ?: "Mac 端拒绝了蓝牙连接请求")
                    }
                    resp
                } catch (ex: Exception) {
                    BluetoothRfcommClient.resetConnectStage()
                    // 兜底：任何异常路径（配对失败、连接异常、解析异常等）都必须清理当前会话，绝不残留僵尸连接。
                    if (connectedSessionId != null) {
                        runCatching {
                            BluetoothRfcommClient.markHandshakeFailed(
                                appCtx,
                                ex.message ?: "蓝牙握手异常",
                                expectedSessionId = connectedSessionId
                            )
                        }
                    }
                    throw ex
                }
            }
        }
    }
}
