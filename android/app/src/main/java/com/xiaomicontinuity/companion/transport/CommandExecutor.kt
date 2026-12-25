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
import org.json.JSONObject

/**
 * 统一反向指令执行器（供 TCP 38902 CommandReceiver 与经典蓝牙 RFCOMM 长连接共用）：
 * 负责鉴权并执行 Mac 下发的 clipboard_sync 与 call_action。
 */
object CommandExecutor {

    fun handleIncomingJson(context: Context, rawJson: String): Protocol.CommandAck {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return Protocol.CommandAck(status = "error", message = "无效 JSON 指令")
        val reqId = obj.optString("reqId").takeIf { it.isNotBlank() }

        val store = ConnectionStore(context)
        val incomingToken = obj.optString("authToken", "")
        val expectedToken = store.activeAuthToken()
        if (expectedToken.isNullOrBlank() || incomingToken != expectedToken) {
            return Protocol.CommandAck(
                reqId = reqId,
                status = "unauthorized",
                message = "鉴权失败，请重新配对"
            )
        }

        return when (Protocol.peekType(rawJson)) {
            Protocol.TYPE_CLIPBOARD_SYNC -> {
                val msg = Protocol.ClipboardSyncMessage.fromJson(rawJson)
                ClipboardSyncHelper.applyIncomingFromMac(context, msg)
                Protocol.CommandAck(reqId = reqId, status = "ok")
            }
            Protocol.TYPE_CALL_ACTION -> {
                val req = Protocol.CallActionRequest.fromJson(rawJson)
                val ack = executeCallAction(context, req.action)
                ack.copy(reqId = reqId)
            }
            else -> {
                Protocol.CommandAck(reqId = reqId, status = "error", message = "不支持的指令类型")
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
                    return Protocol.CommandAck(status = "ok")
                }
            }
        }

        // 双保险兜底：直接触发系统来电通知自带的挂断/接听按钮（无需 ANSWER_PHONE_CALLS 权限）
        if (NotificationForwardService.triggerCachedCallAction(action)) {
            AppLogger.log(context, "CallCtrl", "已通过来电通知动作兜底执行 action=$action")
            return Protocol.CommandAck(status = "ok")
        }

        return if (!granted) {
            Protocol.CommandAck(status = "error", message = "手机尚未授予「来电提醒与挂断」权限，请在手机设置页开启")
        } else {
            Protocol.CommandAck(status = "error", message = "当前无响铃来电或系统拒绝执行该操作")
        }
    }
}
