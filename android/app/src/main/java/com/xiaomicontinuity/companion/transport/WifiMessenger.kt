package com.xiaomicontinuity.companion.transport

import com.xiaomicontinuity.companion.protocol.Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.Socket

/**
 * 向 Mac 端发送测试消息或系统通知（TCP 38900，携带 deviceId + authToken 鉴权）。
 */
class WifiMessenger {

    suspend fun send(
        targetAddress: InetAddress,
        fromDevice: String,
        text: String,
        deviceId: String? = null,
        authToken: String? = null,
        type: String = Protocol.TYPE_CHAT,
        appName: String? = null,
        title: String? = null,
        port: Int = Protocol.MESSAGE_PORT,
        connectTimeoutMillis: Int = 3000
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { socket ->
                socket.connect(java.net.InetSocketAddress(targetAddress, port), connectTimeoutMillis)
                val message = Protocol.ChatMessage(
                    type = type,
                    deviceId = deviceId,
                    authToken = authToken,
                    fromDevice = fromDevice,
                    appName = appName,
                    title = title,
                    text = text,
                    sentAtMillis = System.currentTimeMillis()
                )
                OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8).use { writer ->
                    writer.write(message.toJson())
                    writer.write("\n")
                    writer.flush()
                }
            }
        }
    }
}
