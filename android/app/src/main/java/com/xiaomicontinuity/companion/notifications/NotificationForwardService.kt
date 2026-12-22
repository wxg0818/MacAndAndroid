package com.xiaomicontinuity.companion.notifications

import android.app.Notification
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.transport.ConnectionStore
import com.xiaomicontinuity.companion.transport.WifiMessenger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * 监听手机状态栏新到达的系统通知（短信、微信、各类 App 通知等），
 * 在用户开启「实时转发手机通知」且已配对 Mac 时，提取应用名、标题与完整正文（优先 EXTRA_BIG_TEXT），
 * 通过局域网 TCP 38900 携带鉴权 Token 直发到 Mac。
 */
class NotificationForwardService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val messenger = WifiMessenger()
    private val recentFingerprints = ConcurrentHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return
        if (sbn.isOngoing) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val store = ConnectionStore(applicationContext)
        if (!store.isNotificationForwardEnabled()) return

        val target = store.lastConnected() ?: return
        val token = target.authToken ?: return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val normalText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()

        val body = bigText?.takeIf { it.isNotBlank() }
            ?: normalText?.takeIf { it.isNotBlank() }
            ?: subText?.takeIf { it.isNotBlank() }
            ?: ""

        if (title.isBlank() && body.isBlank()) return

        // 5 秒内相同指纹去重，避免部分系统/短信应用短时间内重复更新同一条通知
        val now = System.currentTimeMillis()
        val fingerprint = "${sbn.packageName}|$title|$body"
        val prev = recentFingerprints[fingerprint]
        if (prev != null && now - prev < 5_000L) return
        recentFingerprints[fingerprint] = now
        if (recentFingerprints.size > 60) {
            recentFingerprints.entries.removeIf { now - it.value > 15_000L }
        }

        val appName = resolveAppLabel(sbn.packageName)
        val deviceId = store.deviceId()
        val fromDevice = "${Build.MANUFACTURER} ${Build.MODEL}"

        serviceScope.launch {
            runCatching {
                val address = InetAddress.getByName(target.ipAddress)
                messenger.send(
                    targetAddress = address,
                    fromDevice = fromDevice,
                    text = body.ifBlank { title },
                    deviceId = deviceId,
                    authToken = token,
                    type = Protocol.TYPE_NOTIFICATION,
                    appName = appName,
                    title = title.ifBlank { null }
                )
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun resolveAppLabel(pkg: String): String {
        return runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrElse { pkg }
    }
}
