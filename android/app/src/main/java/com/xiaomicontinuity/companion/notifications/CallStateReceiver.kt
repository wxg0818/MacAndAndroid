package com.xiaomicontinuity.companion.notifications

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.transport.ConnectionStore
import com.xiaomicontinuity.companion.transport.DeviceStatusCollector
import com.xiaomicontinuity.companion.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 监听系统来电状态变化（RINGING / OFFHOOK / IDLE）并实时推送到 Mac。
 */
class CallStateReceiver : BroadcastReceiver() {

    companion object {
        private val lastFingerprint = AtomicReference<String>("")
        private val lastSentAt = AtomicLong(0L)
    }

    @Suppress("DEPRECATION")
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val appCtx = context.applicationContext
        val store = ConnectionStore(appCtx)
        if (!store.isNotificationForwardEnabled()) return

        val rawState = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val normalizedState = when (rawState) {
            TelephonyManager.EXTRA_STATE_RINGING -> "ringing"
            TelephonyManager.EXTRA_STATE_OFFHOOK -> "offhook"
            TelephonyManager.EXTRA_STATE_IDLE -> "idle"
            else -> return
        }

        val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)?.trim().orEmpty()

        // 同状态短时间防重：若已发过带号码的响铃则忽略空号码重复；若之前发的是空号码，收到真实号码则允许补发更新
        val fp = "$normalizedState|$incomingNumber"
        val now = System.currentTimeMillis()
        val prevFp = lastFingerprint.get()
        if (fp == prevFp && (now - lastSentAt.get()) < 2_500L) {
            return
        }
        if (normalizedState == "ringing" && incomingNumber.isEmpty() &&
            prevFp.startsWith("ringing|") && prevFp.length > "ringing|".length &&
            (now - lastSentAt.get()) < 5_000L
        ) {
            return
        }
        lastFingerprint.set(fp)
        lastSentAt.set(now)

        val target = store.lastConnected() ?: return
        val token = target.authToken?.takeIf { it.isNotBlank() } ?: return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val contactName = if (incomingNumber.isNotEmpty()) {
                    lookupContactName(appCtx, incomingNumber)
                } else {
                    null
                }
                val event = Protocol.CallEventMessage(
                    deviceId = store.deviceId(),
                    authToken = token,
                    fromDevice = DeviceStatusCollector.friendlyDeviceName(appCtx),
                    state = normalizedState,
                    phoneNumber = incomingNumber.ifEmpty { null },
                    contactName = contactName,
                    timestampMillis = now
                )
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(target.ipAddress, Protocol.MESSAGE_PORT), 3_000)
                    socket.soTimeout = 3_000
                    val out = socket.getOutputStream()
                    out.write((event.toJson() + "\n").toByteArray(Charsets.UTF_8))
                    out.flush()
                }
                AppLogger.log(appCtx, "CallRecv", "已转发来电事件 state=$normalizedState -> ${target.ipAddress}")
            } catch (err: Exception) {
                AppLogger.log(appCtx, "CallRecv", "转发来电事件失败", err)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun lookupContactName(context: Context, number: String): String? {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return null

        return runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(number)
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull()
    }
}
