package com.xiaomicontinuity.companion.transport

import com.xiaomicontinuity.companion.protocol.Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 向 Mac 端发起握手与配对认证：
 * - 已信任设备携带 authToken，Mac 直接放行秒连；
 * - 首次连接携带 6 位核对码，等待 Mac 端用户点击「信任并允许」（最多等待 35 秒）。
 */
class HandshakeClient {

    sealed class HandshakeResult {
        data class Success(val response: Protocol.HandshakeResponse) : HandshakeResult()
        data class Failure(val reason: String, val rejected: Boolean = false) : HandshakeResult()
    }

    suspend fun handshake(
        targetAddress: InetAddress,
        deviceId: String,
        phoneName: String,
        phoneIp: String,
        pairingCode: String,
        authToken: String?,
        port: Int = Protocol.MESSAGE_PORT,
        connectTimeoutMillis: Int = 3500,
        readTimeoutMillis: Int = 35_000
    ): HandshakeResult = withContext(Dispatchers.IO) {
        try {
            Socket().use { socket ->
                try {
                    socket.connect(InetSocketAddress(targetAddress, port), connectTimeoutMillis)
                } catch (_: java.net.SocketTimeoutException) {
                    val host = targetAddress.hostAddress ?: targetAddress.hostName
                    return@withContext HandshakeResult.Failure(
                        "连接 Mac 超时（$host:$port），请检查是否在同一 Wi-Fi / Tailscale，或确认 Mac 端处于「局域网 Wi-Fi」模式"
                    )
                } catch (_: java.net.ConnectException) {
                    val host = targetAddress.hostAddress ?: targetAddress.hostName
                    return@withContext HandshakeResult.Failure(
                        "无法连接 Mac（$host:$port），请确认 Mac 端已打开 MacToAndroid 并处于「局域网 Wi-Fi」模式"
                    )
                }
                socket.soTimeout = readTimeoutMillis

                val request = Protocol.HandshakeRequest(
                    deviceId = deviceId,
                    phoneName = phoneName,
                    phoneIp = phoneIp,
                    pairingCode = pairingCode,
                    authToken = authToken
                )
                OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8).use { writer ->
                    writer.write(request.toJson())
                    writer.write("\n")
                    writer.flush()

                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    val line = try {
                        reader.readLine()
                    } catch (_: java.net.SocketTimeoutException) {
                        return@withContext HandshakeResult.Failure(
                            "等待 Mac 端确认超时，请确认 Mac 端已打开并点击「信任并允许」"
                        )
                    }
                    if (line.isNullOrBlank()) {
                        return@withContext HandshakeResult.Failure("Mac 未回应握手请求")
                    }
                    val response = Protocol.HandshakeResponse.fromJson(line)
                    if (response.status == "ok") {
                        HandshakeResult.Success(response)
                    } else {
                        HandshakeResult.Failure(
                            reason = response.reason ?: "Mac 拒绝了连接（${response.status}）",
                            rejected = response.status == "rejected"
                        )
                    }
                }
            }
        } catch (error: Exception) {
            HandshakeResult.Failure("握手失败：${error.message}")
        }
    }
}
