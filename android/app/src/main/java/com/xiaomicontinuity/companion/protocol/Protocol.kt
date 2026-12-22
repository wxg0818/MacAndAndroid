package com.xiaomicontinuity.companion.protocol

import org.json.JSONObject

/**
 * 与 Mac 端 `Protocol.swift` 对应的局域网协议常量和数据结构。
 */
object Protocol {
    /** UDP 发现广播使用的端口。Mac 端在这个端口上监听广播并回应。 */
    const val DISCOVERY_PORT = 38899

    /** Mac 端用于接收消息、通知与握手的 TCP 端口。 */
    const val MESSAGE_PORT = 38900

    /** 双端双向文件流式互传的 TCP 端口。 */
    const val FILE_PORT = 38901

    /** Android 广播的发现请求内容。 */
    const val DISCOVERY_PING = "XIAOMI_CONTINUITY_DISCOVER"

    /** Mac 对发现请求的回应前缀，后面跟 Mac 自己的设备名。 */
    const val DISCOVERY_PONG_PREFIX = "XIAOMI_CONTINUITY_HERE:"

    /** 协议版本号（v2：支持配对确认、Token 鉴权与富通知字段）。 */
    const val PROTOCOL_VERSION = 2

    const val TYPE_HANDSHAKE = "handshake"
    const val TYPE_CHAT = "chat"
    const val TYPE_NOTIFICATION = "notification"

    data class ChatMessage(
        val type: String = TYPE_CHAT,
        val deviceId: String? = null,
        val authToken: String? = null,
        val fromDevice: String,
        val appName: String? = null,
        val title: String? = null,
        val text: String,
        val sentAtMillis: Long
    ) {
        fun toJson(): String = JSONObject().apply {
            put("type", type)
            if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
            if (!authToken.isNullOrBlank()) put("authToken", authToken)
            put("fromDevice", fromDevice)
            if (!appName.isNullOrBlank()) put("appName", appName)
            if (!title.isNullOrBlank()) put("title", title)
            put("text", text)
            put("sentAtMillis", sentAtMillis)
        }.toString()
    }

    /** 手机 -> Mac 的握手请求（首次携带 6 位核对码等待确认；已信任携带 authToken 免密秒连）。 */
    data class HandshakeRequest(
        val deviceId: String,
        val phoneName: String,
        val phoneIp: String,
        val filePort: Int = FILE_PORT,
        val protocolVersion: Int = PROTOCOL_VERSION,
        val pairingCode: String,
        val authToken: String? = null
    ) {
        fun toJson(): String = JSONObject().apply {
            put("type", TYPE_HANDSHAKE)
            put("deviceId", deviceId)
            put("phoneName", phoneName)
            put("phoneIp", phoneIp)
            put("filePort", filePort)
            put("protocolVersion", protocolVersion)
            put("pairingCode", pairingCode)
            if (!authToken.isNullOrBlank()) put("authToken", authToken)
        }.toString()
    }

    /** Mac -> 手机 的握手回应。 */
    data class HandshakeResponse(
        val status: String,
        val macName: String,
        val capabilities: List<String> = emptyList(),
        val authToken: String? = null,
        val reason: String? = null
    ) {
        companion object {
            fun fromJson(raw: String): HandshakeResponse {
                val obj = JSONObject(raw)
                val caps = mutableListOf<String>()
                obj.optJSONArray("capabilities")?.let { arr ->
                    for (i in 0 until arr.length()) caps.add(arr.getString(i))
                }
                return HandshakeResponse(
                    status = obj.optString("status", "error"),
                    macName = obj.optString("macName", "Mac"),
                    capabilities = caps,
                    authToken = obj.optString("authToken").takeIf { it.isNotBlank() },
                    reason = obj.optString("reason").takeIf { it.isNotBlank() }
                )
            }
        }
    }

    fun peekType(raw: String): String {
        return try {
            JSONObject(raw).optString("type", TYPE_CHAT)
        } catch (_: Exception) {
            TYPE_CHAT
        }
    }

    data class FileTransferHeader(
        val deviceId: String? = null,
        val authToken: String? = null,
        val fromDevice: String,
        val fileName: String,
        val fileSize: Long,
        val mimeType: String? = null
    ) {
        fun toJson(): String = JSONObject().apply {
            if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
            if (!authToken.isNullOrBlank()) put("authToken", authToken)
            put("fromDevice", fromDevice)
            put("fileName", fileName)
            put("fileSize", fileSize)
            if (mimeType != null) put("mimeType", mimeType)
        }.toString()

        companion object {
            fun fromJson(raw: String): FileTransferHeader {
                val obj = JSONObject(raw)
                return FileTransferHeader(
                    deviceId = obj.optString("deviceId").takeIf { it.isNotBlank() },
                    authToken = obj.optString("authToken").takeIf { it.isNotBlank() },
                    fromDevice = obj.optString("fromDevice", "Mac"),
                    fileName = obj.optString("fileName", "received_file"),
                    fileSize = obj.getLong("fileSize"),
                    mimeType = obj.optString("mimeType").takeIf { it.isNotBlank() }
                )
            }
        }
    }

    data class FileTransferAck(
        val status: String,
        val message: String? = null
    ) {
        fun toJson(): String = JSONObject().apply {
            put("status", status)
            if (message != null) put("message", message)
        }.toString()

        companion object {
            fun fromJson(raw: String): FileTransferAck {
                val obj = JSONObject(raw)
                return FileTransferAck(
                    status = obj.optString("status", "error"),
                    message = obj.optString("message").takeIf { it.isNotBlank() }
                )
            }
        }
    }
}
