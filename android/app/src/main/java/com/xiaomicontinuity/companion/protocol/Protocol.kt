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

    /** Android 端反向指令监听的 TCP 端口（Mac -> Android：剪贴板、来电控制）。 */
    const val COMMAND_PORT = 38902

    /** 经典蓝牙 RFCOMM（SPP）自定义服务 UUID（与 macOS Protocol.swift 一致）。 */
    const val BLUETOOTH_SERVICE_UUID = "7E4A2C10-8B9F-4C3A-9D1E-6F2A5B8C0001"

    /** macOS 端发布的固定 RFCOMM 高通道号，供 SDP 缓存异常时作为最后兜底直连通道。 */
    const val BLUETOOTH_RFCOMM_CHANNEL = 20

    /** Android 广播的发现请求内容。 */
    const val DISCOVERY_PING = "XIAOMI_CONTINUITY_DISCOVER"

    /** Mac 对发现请求的回应前缀，后面跟 Mac 自己的设备名。 */
    const val DISCOVERY_PONG_PREFIX = "XIAOMI_CONTINUITY_HERE:"

    /** 协议版本号（v3：在 v2 配对鉴权与富通知基础上，新增心跳、设备状态、剪贴板、来电管理与蓝牙通道）。 */
    const val PROTOCOL_VERSION = 3

    const val TYPE_HANDSHAKE = "handshake"
    const val TYPE_HANDSHAKE_RESPONSE = "handshake_response"
    const val TYPE_CHAT = "chat"
    const val TYPE_NOTIFICATION = "notification"
    const val TYPE_HEARTBEAT = "heartbeat"
    const val TYPE_HEARTBEAT_RESPONSE = "heartbeat_response"
    const val TYPE_CLIPBOARD_SYNC = "clipboard_sync"
    const val TYPE_CALL_EVENT = "call_event"
    const val TYPE_CALL_ACTION = "call_action"
    const val TYPE_COMMAND_ACK = "command_ack"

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
        val reqId: String? = null,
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
            if (!reqId.isNullOrBlank()) put("reqId", reqId)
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

    /** 手机 -> Mac 的心跳与设备状态快照。 */
    data class HeartbeatRequest(
        val reqId: String? = null,
        val deviceId: String,
        val authToken: String,
        val fromDevice: String,
        val seq: Int,
        val sentAtMillis: Long,
        val batteryLevel: Int? = null,
        val isCharging: Boolean? = null,
        val bluetoothEnabled: Boolean? = null,
        val networkType: String? = null,
        val lastRttMs: Int? = null,
        val packetLossRate: Double? = null,
        val notificationListenerBound: Boolean? = null
    ) {
        fun toJson(): String = JSONObject().apply {
            put("type", TYPE_HEARTBEAT)
            if (!reqId.isNullOrBlank()) put("reqId", reqId)
            put("deviceId", deviceId)
            put("authToken", authToken)
            put("fromDevice", fromDevice)
            put("seq", seq)
            put("sentAtMillis", sentAtMillis)
            if (batteryLevel != null) put("batteryLevel", batteryLevel)
            if (isCharging != null) put("isCharging", isCharging)
            if (bluetoothEnabled != null) put("bluetoothEnabled", bluetoothEnabled)
            if (!networkType.isNullOrBlank()) put("networkType", networkType)
            if (lastRttMs != null) put("lastRttMs", lastRttMs)
            if (packetLossRate != null) put("packetLossRate", packetLossRate)
            if (notificationListenerBound != null) put("notificationListenerBound", notificationListenerBound)
        }.toString()
    }

    /** Mac -> 手机 的心跳回包（支持捎带待同步剪贴板兜底）。 */
    data class HeartbeatResponse(
        val status: String,
        val seq: Int,
        val echoSentAtMillis: Long,
        val reason: String? = null,
        val pendingClipboard: ClipboardSyncMessage? = null
    ) {
        companion object {
            fun fromJson(raw: String): HeartbeatResponse {
                val obj = JSONObject(raw)
                val clipObj = obj.optJSONObject("pendingClipboard")
                return HeartbeatResponse(
                    status = obj.optString("status", "error"),
                    seq = obj.optInt("seq", 0),
                    echoSentAtMillis = obj.optLong("echoSentAtMillis", 0L),
                    reason = obj.optString("reason").takeIf { it.isNotBlank() },
                    pendingClipboard = clipObj?.let { ClipboardSyncMessage.fromJson(it.toString()) }
                )
            }
        }
    }

    /** 双向剪贴板同步消息。 */
    data class ClipboardSyncMessage(
        val deviceId: String? = null,
        val authToken: String? = null,
        val fromDevice: String,
        val origin: String,
        val contentHash: String,
        val text: String,
        val sentAtMillis: Long
    ) {
        fun toJson(): String = JSONObject().apply {
            put("type", TYPE_CLIPBOARD_SYNC)
            if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
            if (!authToken.isNullOrBlank()) put("authToken", authToken)
            put("fromDevice", fromDevice)
            put("origin", origin)
            put("contentHash", contentHash)
            put("text", text)
            put("sentAtMillis", sentAtMillis)
        }.toString()

        companion object {
            fun fromJson(raw: String): ClipboardSyncMessage {
                val obj = JSONObject(raw)
                return ClipboardSyncMessage(
                    deviceId = obj.optString("deviceId").takeIf { it.isNotBlank() },
                    authToken = obj.optString("authToken").takeIf { it.isNotBlank() },
                    fromDevice = obj.optString("fromDevice", "Mac"),
                    origin = obj.optString("origin", "mac"),
                    contentHash = obj.optString("contentHash", ""),
                    text = obj.optString("text", ""),
                    sentAtMillis = obj.optLong("sentAtMillis", System.currentTimeMillis())
                )
            }
        }
    }

    /** 手机 -> Mac 的来电状态事件。 */
    data class CallEventMessage(
        val deviceId: String,
        val authToken: String,
        val fromDevice: String,
        val state: String, // "ringing" | "offhook" | "idle"
        val phoneNumber: String? = null,
        val contactName: String? = null,
        val timestampMillis: Long = System.currentTimeMillis()
    ) {
        fun toJson(): String = JSONObject().apply {
            put("type", TYPE_CALL_EVENT)
            put("deviceId", deviceId)
            put("authToken", authToken)
            put("fromDevice", fromDevice)
            put("state", state)
            if (!phoneNumber.isNullOrBlank()) put("phoneNumber", phoneNumber)
            if (!contactName.isNullOrBlank()) put("contactName", contactName)
            put("timestampMillis", timestampMillis)
        }.toString()
    }

    /** Mac -> 手机 的来电控制指令。 */
    data class CallActionRequest(
        val deviceId: String? = null,
        val authToken: String? = null,
        val action: String, // "reject" | "accept"
        val sentAtMillis: Long = System.currentTimeMillis()
    ) {
        companion object {
            fun fromJson(raw: String): CallActionRequest {
                val obj = JSONObject(raw)
                return CallActionRequest(
                    deviceId = obj.optString("deviceId").takeIf { it.isNotBlank() },
                    authToken = obj.optString("authToken").takeIf { it.isNotBlank() },
                    action = obj.optString("action", ""),
                    sentAtMillis = obj.optLong("sentAtMillis", System.currentTimeMillis())
                )
            }
        }
    }

    /** 反向指令通用回包。 */
    data class CommandAck(
        val reqId: String? = null,
        val status: String,
        val message: String? = null
    ) {
        fun toJson(): String = JSONObject().apply {
            put("type", TYPE_COMMAND_ACK)
            if (!reqId.isNullOrBlank()) put("reqId", reqId)
            put("status", status)
            if (!message.isNullOrBlank()) put("message", message)
        }.toString()
    }
}
