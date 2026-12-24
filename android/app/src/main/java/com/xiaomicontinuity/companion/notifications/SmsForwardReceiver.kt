package com.xiaomicontinuity.companion.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.util.Log
import com.xiaomicontinuity.companion.BuildConfig
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.transport.ConnectionStore
import com.xiaomicontinuity.companion.transport.DeviceStatusCollector
import com.xiaomicontinuity.companion.transport.WifiMessenger
import com.xiaomicontinuity.companion.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.net.InetAddress

/**
 * 可选短信直读接收器（需用户手动授予 RECEIVE_SMS 权限）：
 * 直接从系统 SMS_RECEIVED 广播拼接完整短信正文（含验证码）转发到 Mac，
 * 绕开 Android 15 / HyperOS 对第三方 NotificationListenerService 的短信内容脱敏折叠。
 *
 * 诊断设计：转发在任意中间环节被阻断时，除了写 Logcat，还会尝试把原因作为一条
 * appName="短信诊断" 的通知消息发给已配对的 Mac，这样不用连电脑看 Logcat，
 * 直接在 Mac 端“运行日志”里就能看到卡在哪一步（总开关未开 / 未配对 / token 失效 / 发送异常）。
 * 注意：若失败原因恰好是“未配对”或“token 失效”，诊断消息本身也发不出去，这是网络链路的本质限制，
 * 此时只能退回看 Logcat（adb logcat -s SmsForwardReceiver）。
 */
class SmsForwardReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "SmsForwardReceiver"
        private const val DIAG_APP_NAME = "短信诊断"
    }

    private fun reportDiagnostic(context: Context, store: ConnectionStore, reason: String) {
        if (!BuildConfig.ENABLE_DEV_LOGS) return
        Log.w(TAG, "短信转发被阻断：$reason")
        val target = store.lastConnected() ?: return
        val token = target.authToken ?: return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                val messenger = WifiMessenger()
                val address = InetAddress.getByName(target.ipAddress)
                messenger.send(
                    targetAddress = address,
                    fromDevice = DeviceStatusCollector.friendlyDeviceName(context),
                    text = reason,
                    deviceId = store.deviceId(),
                    authToken = token,
                    type = Protocol.TYPE_NOTIFICATION,
                    appName = DIAG_APP_NAME,
                    title = "短信未转发"
                )
            }
        }
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val appCtx = context.applicationContext
        val store = ConnectionStore(appCtx)
        AppLogger.log(appCtx, "SmsRecv", "收到系统 SMS_RECEIVED 广播")

        if (!store.isNotificationForwardEnabled() || !store.isSmsDirectForwardEnabled()) {
            val reason = when {
                !store.isNotificationForwardEnabled() && !store.isSmsDirectForwardEnabled() ->
                    "总开关「实时转发手机通知」和「短信正文直读」均未开启"
                !store.isNotificationForwardEnabled() ->
                    "总开关「实时转发手机通知」未开启，即使短信直读已开"
                else -> "「短信正文直读」开关未开启"
            }
            AppLogger.log(appCtx, "SmsRecv", "跳过转发：$reason")
            reportDiagnostic(appCtx, store, reason)
            return
        }

        val target = store.lastConnected()
        if (target == null) {
            Log.w(TAG, "未找到已配对的 Mac，无法上报诊断消息")
            AppLogger.log(appCtx, "SmsRecv", "跳过转发：未找到已配对的 Mac")
            return
        }
        val token = target.authToken
        if (token == null) {
            Log.w(TAG, "与 ${target.label} 的配对 token 缺失，请在手机端重新配对")
            AppLogger.log(appCtx, "SmsRecv", "跳过转发：缺少 authToken target=${target.ipAddress}")
            return
        }

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) {
            Log.w(TAG, "系统广播未携带短信内容（getMessagesFromIntent 为空）")
            AppLogger.log(appCtx, "SmsRecv", "广播未携带短信内容（getMessagesFromIntent 为空）")
            reportDiagnostic(appCtx, store, "系统短信广播未携带正文内容（getMessagesFromIntent 为空）")
            return
        }

        // 按发件人合并长短信分段
        val grouped = LinkedHashMap<String, StringBuilder>()
        for (sms in messages) {
            val sender = sms.displayOriginatingAddress?.trim().orEmpty().ifBlank { "未知号码" }
            val body = sms.displayMessageBody.orEmpty()
            grouped.getOrPut(sender) { StringBuilder() }.append(body)
        }

        val deviceId = store.deviceId()
        val fromDevice = DeviceStatusCollector.friendlyDeviceName(appCtx)
        val pendingResult = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val messenger = WifiMessenger()
                val address = InetAddress.getByName(target.ipAddress)
                for ((sender, contentBuilder) in grouped) {
                    val fullBody = contentBuilder.toString().trim()
                    if (fullBody.isBlank()) continue
                    NotificationForwardService.markSmsDirectForwarded()
                    AppLogger.log(
                        appCtx,
                        "SmsRecv",
                        "准备转发短信 sender=$sender len=${fullBody.length} -> ${target.ipAddress}:${Protocol.MESSAGE_PORT}"
                    )
                    val result = messenger.send(
                        targetAddress = address,
                        fromDevice = fromDevice,
                        text = fullBody,
                        deviceId = deviceId,
                        authToken = token,
                        type = Protocol.TYPE_NOTIFICATION,
                        appName = "短信",
                        title = sender
                    )
                    val error = result.exceptionOrNull()
                    if (error != null) {
                        Log.e(TAG, "短信发送失败（来自 $sender）：${error.message}", error)
                        AppLogger.log(appCtx, "SmsRecv", "短信发送失败 sender=$sender -> ${target.ipAddress}", error)
                        reportDiagnostic(appCtx, store, "短信发送失败（来自 $sender）：${error.message ?: "未知错误"}")
                    } else {
                        AppLogger.log(appCtx, "SmsRecv", "短信发送成功 sender=$sender -> ${target.ipAddress}")
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
