package com.xiaomicontinuity.companion.discovery

import com.xiaomicontinuity.companion.protocol.Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketException
import java.net.SocketTimeoutException

/**
 * 局域网内发现 Mac 端：Android 向广播地址发送 UDP 包，在一个固定的时间窗口内
 * 持续收集所有回应（而不是收到第一个就返回），这样当局域网里有多台 Mac 在跑
 * 本应用时，用户可以从列表里选择要连接哪一台，而不是被绑定到"最先回应的那台"。
 *
 * 已知局限（如实标注，不假装是生产级方案，详见 docs/PHONEBRIDGE_ANALYSIS.md 的同类风险提示）：
 * - 广播地址 255.255.255.255 在部分路由器/热点配置（AP/客户端隔离）下可能根本到不了对端，
 *   这也是下面提供"手动输入 IP"兜底路径的原因。
 * - 没有做 mDNS，发现仅限同一链路广播域内，不支持跨子网。
 */
class UdpDiscovery {

    data class DiscoveredMac(
        val address: InetAddress,
        val label: String,
        /** 这台 Mac 是不是上次连接过的那台，用于列表排序和 UI 提示，由调用方根据本地记忆传入判断结果后设置。 */
        val isLastConnected: Boolean = false
    )

    /**
     * 发送一次发现广播，在 [windowMillis] 毫秒的时间窗口内持续收集所有回应，
     * 按 IP 地址去重（同一台 Mac 可能因为多网卡或重复包回应多次）。
     * 返回按回应顺序排列的设备列表；一个都没收到则返回空列表（不是 null，方便调用方统一处理"为空"分支）。
     */
    suspend fun discoverAll(windowMillis: Int = 2500): List<DiscoveredMac> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DiscoveredMac>() // 以 IP 字符串去重，保留首次出现的顺序

        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                // soTimeout 控制单次 receive() 的最长等待；窗口内到期后反复用剩余时间继续收。
                val pingBytes = Protocol.DISCOVERY_PING.toByteArray(Charsets.UTF_8)
                val broadcastAddress = InetAddress.getByName("255.255.255.255")
                val pingPacket = DatagramPacket(
                    pingBytes, pingBytes.size, broadcastAddress, Protocol.DISCOVERY_PORT
                )
                socket.send(pingPacket)

                val deadline = System.currentTimeMillis() + windowMillis
                val buffer = ByteArray(512)
                while (true) {
                    val remaining = (deadline - System.currentTimeMillis()).toInt()
                    if (remaining <= 0) break
                    socket.soTimeout = remaining
                    val responsePacket = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(responsePacket)
                        val text = String(responsePacket.data, 0, responsePacket.length, Charsets.UTF_8)
                        if (text.startsWith(Protocol.DISCOVERY_PONG_PREFIX)) {
                            val label = text.removePrefix(Protocol.DISCOVERY_PONG_PREFIX)
                            val hostAddress = responsePacket.address.hostAddress ?: continue
                            // 同一 IP 多次回应时保留最新的 label（理论上不会变化，但以防万一）。
                            found[hostAddress] = DiscoveredMac(
                                address = responsePacket.address,
                                label = label
                            )
                        }
                    } catch (_: SocketTimeoutException) {
                        break // 窗口到期，正常退出，不是错误
                    }
                }
            }
        } catch (_: SocketException) {
            // 网络不可用等情况：返回已收集到的结果（可能为空），不向上抛异常中断整个扫描流程。
        }

        found.values.toList()
    }

    companion object {
        /**
         * 把用户手动输入的 IP 地址转换为 [DiscoveredMac]，用于广播被路由器隔离、
         * 发现失败时的兜底连接方式。不校验这台机器是否真的在跑 Mac 端服务——
         * 后续的握手步骤（见 HandshakeClient）会验证这一点。
         */
        fun fromManualInput(ipAddress: String, label: String = ipAddress): DiscoveredMac? {
            return try {
                DiscoveredMac(address = InetAddress.getByName(ipAddress.trim()), label = label)
            } catch (_: Exception) {
                null
            }
        }
    }
}
