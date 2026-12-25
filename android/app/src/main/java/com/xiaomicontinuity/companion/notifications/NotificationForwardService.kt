package com.xiaomicontinuity.companion.notifications

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.transport.CommandReceiver
import com.xiaomicontinuity.companion.transport.ConnectionStore
import com.xiaomicontinuity.companion.transport.DeviceStatusCollector
import com.xiaomicontinuity.companion.transport.HeartbeatManager
import com.xiaomicontinuity.companion.transport.WifiMessenger
import com.xiaomicontinuity.companion.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 监听手机状态栏新到达的系统通知（短信、微信、各类 App 通知等），
 * 在用户开启「实时转发手机通知」且已配对 Mac 时，提取应用名、标题与完整正文
 * （依次解析 MessagingStyle / InboxStyle / BigText / Text / SubText），
 * 过滤前台服务与系统运行噪声通知，并通过局域网 TCP 38900 携带鉴权 Token 直发到 Mac。
 */
class NotificationForwardService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val messenger = WifiMessenger()
    private val recentFingerprints = ConcurrentHashMap<String, Long>()
    private val activeCallNotificationKeys = ConcurrentHashMap.newKeySet<String>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        _listenerConnected.value = true
        HeartbeatManager.start(applicationContext)
        CommandReceiver.start(applicationContext)
        AppLogger.log(applicationContext, "NotifySvc", "NotificationListenerService 已连接系统通知通道")
    }

    override fun onListenerDisconnected() {
        _listenerConnected.value = false
        AppLogger.log(applicationContext, "NotifySvc", "NotificationListenerService 已与系统断开")
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return

        val notification = sbn.notification ?: return
        val pkg = sbn.packageName

        // 系统来电通知（通常带 isOngoing=true）在过滤 ongoing 之前优先识别并转发为 call_event，
        // 作为澎湃 OS 拦截/脱敏 PHONE_STATE 广播时的强兜底链路。
        if (isIncomingCallNotification(pkg, notification)) {
            handleCallNotification(sbn, notification)
            return
        }

        if (sbn.isOngoing) return
        if (isSystemNoiseNotification(notification)) {
            AppLogger.log(applicationContext, "NotifySvc", "忽略系统噪声通知 pkg=$pkg flags=${notification.flags} cat=${notification.category}")
            return
        }

        val store = ConnectionStore(applicationContext)
        if (!store.isNotificationForwardEnabled()) {
            AppLogger.log(applicationContext, "NotifySvc", "跳过转发（总开关未开启）pkg=$pkg")
            return
        }

        val token = store.activeAuthToken()
        if (token.isNullOrBlank()) {
            AppLogger.log(applicationContext, "NotifySvc", "跳过转发（未配对或缺少 authToken）pkg=$pkg")
            return
        }

        val extras = notification.extras ?: return
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val (body, sourceField) = extractBestBodyWithSource(extras)
        val title = rawTitle

        if (title.isBlank() && body.isBlank()) {
            AppLogger.log(applicationContext, "NotifySvc", "跳过空通知 pkg=$pkg")
            return
        }
        if (isNoiseText(title, body)) {
            AppLogger.log(applicationContext, "NotifySvc", "忽略保活文案通知 pkg=$pkg title=$title")
            return
        }

        val appName = resolveAppLabel(pkg)
        val deviceId = store.deviceId()
        val fromDevice = DeviceStatusCollector.friendlyDeviceName(applicationContext)

        // 若是短信应用通知：优先避免重复，并在收到脱敏占位符时通过 READ_SMS 反查收件箱最新短信正文
        if (isSmsPackage(pkg, appName)) {
            if (wasSmsDirectForwardedRecently()) {
                AppLogger.log(applicationContext, "NotifySvc", "短信已由直读广播转发，跳过重复通知 pkg=$pkg")
                return
            }
            if (isRedactedSmsPlaceholder(body)) {
                serviceScope.launch {
                    // 稍等 350ms：让 SmsForwardReceiver（若未被拦截）先执行，同时确保系统已把短信写入收件箱
                    delay(350L)
                    if (wasSmsDirectForwardedRecently()) {
                        AppLogger.log(applicationContext, "NotifySvc", "延迟检查：短信已由直读广播转发，跳过反查 pkg=$pkg")
                        return@launch
                    }

                    var finalTitle = title
                    var finalBody = body
                    var srcTag = sourceField

                    if (store.isSmsDirectForwardEnabled() && ConnectionStore.isReadSmsPermissionGranted(applicationContext)) {
                        val latest = queryLatestInboxSms()
                        if (latest != null) {
                            val (smsId, sender, smsBody) = latest
                            if (smsId == lastForwardedInboxSmsId.get()) {
                                AppLogger.log(applicationContext, "NotifySvc", "收件箱最新短信已转发过（id=$smsId），跳过重复")
                                return@launch
                            }
                            lastForwardedInboxSmsId.set(smsId)
                            finalTitle = title.ifBlank { sender }
                            finalBody = smsBody
                            srcTag = "READ_SMS_INBOX"
                            AppLogger.log(
                                applicationContext,
                                "NotifySvc",
                                "READ_SMS 收件箱反查命中 id=$smsId sender=$sender bodyLen=${smsBody.length}"
                            )
                        } else {
                            AppLogger.log(
                                applicationContext,
                                "NotifySvc",
                                "READ_SMS 收件箱反查未读到 30 秒内新短信（可能受小米「通知类短信」权限限制），兜底转发原摘要"
                            )
                        }
                    } else {
                        AppLogger.log(
                            applicationContext,
                            "NotifySvc",
                            "未授予 READ_SMS 权限或已关闭短信直读，兜底转发原摘要 body=$body"
                        )
                    }

                    val nowMs = System.currentTimeMillis()
                    val fp = "$pkg|$finalTitle|$finalBody"
                    val prevMs = recentFingerprints[fp]
                    if (prevMs != null && nowMs - prevMs < 5_000L) {
                        AppLogger.log(applicationContext, "NotifySvc", "5秒指纹去重跳过 pkg=$pkg")
                        return@launch
                    }
                    recentFingerprints[fp] = nowMs

                    AppLogger.log(
                        applicationContext,
                        "NotifySvc",
                        "准备转发 pkg=$pkg app=$appName src=$srcTag bodyLen=${finalBody.length}"
                    )
                    val msgJson = Protocol.ChatMessage(
                        type = Protocol.TYPE_NOTIFICATION,
                        deviceId = deviceId,
                        authToken = token,
                        fromDevice = fromDevice,
                        appName = appName,
                        title = finalTitle.ifBlank { null },
                        text = finalBody.ifBlank { finalTitle },
                        sentAtMillis = System.currentTimeMillis()
                    ).toJson()
                    val res = com.xiaomicontinuity.companion.transport.TransportRouter.sendOneWayJson(
                        applicationContext,
                        msgJson
                    )
                    if (res.isSuccess) {
                        AppLogger.log(applicationContext, "NotifySvc", "转发成功 pkg=$pkg src=$srcTag (${res.getOrNull()?.label})")
                    } else {
                        AppLogger.log(applicationContext, "NotifySvc", "转发失败 pkg=$pkg", res.exceptionOrNull())
                    }
                }
                return
            }
        }

        // 5 秒内相同指纹去重，避免部分系统/短信应用短时间内重复更新同一条通知
        val now = System.currentTimeMillis()
        val fingerprint = "$pkg|$title|$body"
        val prev = recentFingerprints[fingerprint]
        if (prev != null && now - prev < 5_000L) {
            AppLogger.log(applicationContext, "NotifySvc", "5秒指纹去重跳过 pkg=$pkg")
            return
        }
        recentFingerprints[fingerprint] = now
        if (recentFingerprints.size > 60) {
            recentFingerprints.entries.removeIf { now - it.value > 15_000L }
        }

        AppLogger.log(
            applicationContext,
            "NotifySvc",
            "准备转发 pkg=$pkg app=$appName src=$sourceField bodyLen=${body.length}"
        )

        serviceScope.launch {
            val msgJson = Protocol.ChatMessage(
                type = Protocol.TYPE_NOTIFICATION,
                deviceId = deviceId,
                authToken = token,
                fromDevice = fromDevice,
                appName = appName,
                title = title.ifBlank { null },
                text = body.ifBlank { title },
                sentAtMillis = System.currentTimeMillis()
            ).toJson()
            val result = com.xiaomicontinuity.companion.transport.TransportRouter.sendOneWayJson(
                applicationContext,
                msgJson
            )
            if (result.isSuccess) {
                AppLogger.log(applicationContext, "NotifySvc", "转发成功 pkg=$pkg (${result.getOrNull()?.label})")
            } else {
                AppLogger.log(applicationContext, "NotifySvc", "转发失败 pkg=$pkg", result.exceptionOrNull())
            }
        }
    }

    /**
     * 按信息完整度由高到低提取通知正文，并返回命中字段名以便日志诊断。
     */
    private fun extractBestBodyWithSource(extras: Bundle): Pair<String, String> {
        val messagingText = extractLatestMessagingText(extras)
        if (!messagingText.isNullOrBlank()) return messagingText to "EXTRA_MESSAGES"

        val linesText = extractInboxLinesText(extras)
        if (!linesText.isNullOrBlank()) return linesText to "EXTRA_TEXT_LINES"

        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        if (!bigText.isNullOrBlank()) return bigText to "EXTRA_BIG_TEXT"

        val normalText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
        if (!normalText.isNullOrBlank()) return normalText to "EXTRA_TEXT"

        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()
        if (!subText.isNullOrBlank()) return subText to "EXTRA_SUB_TEXT"

        return "" to "NONE"
    }

    @Suppress("DEPRECATION")
    private fun extractLatestMessagingText(extras: Bundle): String? {
        val parcelables = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        for (i in parcelables.indices.reversed()) {
            val bundle = parcelables[i] as? Bundle ?: continue
            val text = bundle.getCharSequence("text")?.toString()?.trim()
            if (!text.isNullOrBlank()) {
                return text
            }
        }
        return null
    }

    private fun extractInboxLinesText(extras: Bundle): String? {
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES) ?: return null
        val nonBlank = lines.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
        if (nonBlank.isEmpty()) return null
        // 多条折叠时优先返回最新一条
        return nonBlank.last()
    }

    private fun isSystemNoiseNotification(notification: Notification): Boolean {
        val flags = notification.flags
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return true
        if ((flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) return true

        return when (notification.category) {
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_TRANSPORT -> true
            else -> false
        }
    }

    private fun isNoiseText(title: String, body: String): Boolean {
        if (body.contains("点按即可了解详情或停止应用") || body.contains("触摸即可了解详情或停止应用")) {
            return true
        }
        if (title.endsWith("正在运行") && (body.isBlank() || body.contains("详情") || body.contains("停止"))) {
            return true
        }
        if (body.contains("正在后台运行") || body.contains("正在显示在其他应用上层")) {
            return true
        }
        return false
    }

    private fun isSmsPackage(pkg: String, appName: String): Boolean {
        val lower = pkg.lowercase()
        return lower.contains(".mms") ||
            lower.contains("messaging") ||
            lower.contains(".sms") ||
            appName == "短信"
    }

    private fun isRedactedSmsPlaceholder(body: String): Boolean {
        val trimmed = body.trim()
        return REDACTED_SMS_REGEX.matches(trimmed) ||
            trimmed == "有新信息" ||
            trimmed == "收到一条新短信" ||
            trimmed == "新信息"
    }

    /**
     * 通过 content://sms/inbox 反查最近 30 秒内收到的最新一条短信，返回 (id, sender, body)。
     */
    private fun queryLatestInboxSms(maxAgeMillis: Long = 30_000L): Triple<Long, String, String>? {
        return runCatching {
            val projection = arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE
            )
            contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val id = cursor.getLong(0)
                val sender = cursor.getString(1)?.trim().orEmpty().ifBlank { "未知号码" }
                val body = cursor.getString(2)?.trim().orEmpty()
                val dateMs = cursor.getLong(3)
                val age = System.currentTimeMillis() - dateMs
                if (body.isBlank() || age > maxAgeMillis) {
                    return@use null
                }
                Triple(id, sender, body)
            }
        }.onFailure { err ->
            AppLogger.log(applicationContext, "NotifySvc", "查询短信收件箱失败", err)
        }.getOrNull()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        if (sbn == null) return
        if (activeCallNotificationKeys.remove(sbn.key)) {
            if (activeCallNotificationKeys.isEmpty()) {
                clearCachedCallActions()
                sendCallEventToMac(state = "idle", phoneNumber = null, contactName = null)
            }
        }
    }

    private fun isIncomingCallNotification(pkg: String, notification: Notification): Boolean {
        if (notification.category == Notification.CATEGORY_CALL) {
            return true
        }
        val lower = pkg.lowercase()
        val isDialerPkg = lower.contains("incallui") ||
            lower.contains("dialer") ||
            lower.contains("telecom") ||
            lower == "com.android.phone"
        return isDialerPkg && notification.extras != null
    }

    private fun handleCallNotification(sbn: StatusBarNotification, notification: Notification) {
        val store = ConnectionStore(applicationContext)
        if (!store.isNotificationForwardEnabled()) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val (body, _) = extractBestBodyWithSource(extras)
        val combined = "$title $body".lowercase()

        val isAnswered = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) ||
            combined.contains("正在通话") ||
            combined.contains("通话中") ||
            combined.contains("ongoing call")

        val isEndedOrMissed = combined.contains("未接来电") ||
            combined.contains("missed call") ||
            combined.contains("已取消") ||
            combined.contains("已挂断") ||
            combined.contains("通话结束") ||
            combined.contains("通话已结束") ||
            combined.contains("未接听") ||
            combined.contains("已拒绝") ||
            combined.contains("对方忙") ||
            combined.contains("canceled") ||
            combined.contains("cancelled") ||
            combined.contains("declined") ||
            combined.contains("call ended")

        if (isEndedOrMissed) {
            val hadActive = activeCallNotificationKeys.remove(sbn.key) || activeCallNotificationKeys.isNotEmpty()
            activeCallNotificationKeys.clear()
            clearCachedCallActions()
            if (hadActive) {
                sendCallEventToMac(state = "idle", phoneNumber = null, contactName = null)
            }
            return
        }

        val callState = if (isAnswered) "offhook" else "ringing"
        if (callState == "ringing") {
            activeCallNotificationKeys.add(sbn.key)
            cacheCallNotificationActions(notification)
        } else {
            activeCallNotificationKeys.remove(sbn.key)
            clearCachedCallActions()
        }

        val phoneRegex = Regex("""[\d+\-\s]{5,}""")
        val detectedNumber = when {
            phoneRegex.matches(title) -> title
            phoneRegex.matches(body) -> body
            else -> null
        }
        val detectedName = when {
            title.isNotBlank() && title != detectedNumber -> title
            else -> null
        }

        sendCallEventToMac(state = callState, phoneNumber = detectedNumber, contactName = detectedName)
    }

    private fun sendCallEventToMac(state: String, phoneNumber: String?, contactName: String?) {
        val store = ConnectionStore(applicationContext)
        val token = store.activeAuthToken() ?: return
        val deviceId = store.deviceId()
        val fromDevice = DeviceStatusCollector.friendlyDeviceName(applicationContext)

        serviceScope.launch {
            val event = Protocol.CallEventMessage(
                deviceId = deviceId,
                authToken = token,
                fromDevice = fromDevice,
                state = state,
                phoneNumber = phoneNumber,
                contactName = contactName,
                timestampMillis = System.currentTimeMillis()
            )
            val res = com.xiaomicontinuity.companion.transport.TransportRouter.sendOneWayJson(
                applicationContext,
                event.toJson(),
                3_000
            )
            if (res.isSuccess) {
                AppLogger.log(applicationContext, "NotifySvc", "已通过通知通道转发来电事件 state=$state (${res.getOrNull()?.label})")
            } else {
                AppLogger.log(applicationContext, "NotifySvc", "通知通道转发来电事件失败", res.exceptionOrNull())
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

    companion object {
        private val lastSmsDirectForwardAt = AtomicLong(0L)
        private val lastForwardedInboxSmsId = AtomicLong(-1L)
        private val REDACTED_SMS_REGEX = Regex("""^\[?\d+条\]?有新信息$""")
        private val _listenerConnected = MutableStateFlow(false)
        val listenerConnected: StateFlow<Boolean> = _listenerConnected.asStateFlow()
        private val cachedRejectCallIntent = AtomicReference<PendingIntent?>(null)
        private val cachedAcceptCallIntent = AtomicReference<PendingIntent?>(null)

        private fun cacheCallNotificationActions(notification: Notification) {
            val actions = notification.actions ?: return
            var rejectIntent: PendingIntent? = null
            var acceptIntent: PendingIntent? = null
            for (act in actions) {
                val label = act.title?.toString()?.trim()?.lowercase().orEmpty()
                val pi = act.actionIntent ?: continue
                if (label.contains("挂断") || label.contains("拒接") || label.contains("拒绝") ||
                    label.contains("decline") || label.contains("reject") ||
                    label.contains("dismiss") || label.contains("hang") || label.contains("end")
                ) {
                    rejectIntent = pi
                } else if (label.contains("接听") || label.contains("应答") ||
                    label.contains("answer") || label.contains("accept")
                ) {
                    acceptIntent = pi
                }
            }
            if (rejectIntent != null) cachedRejectCallIntent.set(rejectIntent)
            if (acceptIntent != null) cachedAcceptCallIntent.set(acceptIntent)
        }

        private fun clearCachedCallActions() {
            cachedRejectCallIntent.set(null)
            cachedAcceptCallIntent.set(null)
        }

        /** 免权限兜底：直接触发系统来电通知上自带的「挂断 / 接听」PendingIntent。 */
        fun triggerCachedCallAction(action: String): Boolean {
            val intent = when (action) {
                "reject" -> cachedRejectCallIntent.get()
                "accept" -> cachedAcceptCallIntent.get()
                else -> null
            } ?: return false
            return runCatching {
                intent.send()
                clearCachedCallActions()
                true
            }.getOrDefault(false)
        }

        fun markSmsDirectForwarded() {
            lastSmsDirectForwardAt.set(System.currentTimeMillis())
        }

        fun wasSmsDirectForwardedRecently(windowMs: Long = 6_000L): Boolean {
            val last = lastSmsDirectForwardAt.get()
            return last > 0L && (System.currentTimeMillis() - last) < windowMs
        }

        /**
         * 温和请求系统重新绑定 NotificationListenerService（适用于覆盖安装后系统未自动拉起服务）。
         */
        fun requestSystemRebind(context: Context) {
            val appCtx = context.applicationContext
            val component = ComponentName(appCtx, NotificationForwardService::class.java)
            runCatching {
                requestRebind(component)
                AppLogger.log(appCtx, "NotifySvc", "已向系统发送 requestRebind 请求")
            }.onFailure { err ->
                AppLogger.log(appCtx, "NotifySvc", "requestRebind 调用失败", err)
            }
        }

        /**
         * 强制切换组件可用状态 + requestRebind，解决 MIUI / HyperOS 覆盖安装后的“假授权未绑定”状态。
         */
        fun forceRebind(context: Context) {
            val appCtx = context.applicationContext
            val component = ComponentName(appCtx, NotificationForwardService::class.java)
            runCatching {
                val pm = appCtx.packageManager
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
                requestRebind(component)
                AppLogger.log(appCtx, "NotifySvc", "已执行强制重绑（Component Toggle + requestRebind）")
            }.onFailure { err ->
                AppLogger.log(appCtx, "NotifySvc", "强制重绑失败", err)
            }
        }
    }
}
