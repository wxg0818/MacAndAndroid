package com.xiaomicontinuity.companion.transport

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.xiaomicontinuity.companion.MainActivity
import com.xiaomicontinuity.companion.R

/**
 * 蓝牙直连前台保活服务（foregroundServiceType="connectedDevice"）：
 * 仅在经典蓝牙 RFCOMM 连接激活时启动，防止 Android 14+ / HyperOS 息屏回收蓝牙 Socket。
 */
class BluetoothForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val macLabel = intent?.getStringExtra(EXTRA_MAC_LABEL)?.takeIf { it.isNotBlank() } ?: "Mac"
        ensureChannel()
        val notification = buildNotification(macLabel)

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "蓝牙直连保活",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "无网环境下保持与 Mac 的经典蓝牙长连接不断开"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(macLabel: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("AndroidToMac 蓝牙直连中")
            .setContentText("已通过蓝牙连接至 $macLabel，通知与来电实时同步中")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "android_to_mac_bt_keepalive"
        private const val NOTIFICATION_ID = 38903
        private const val EXTRA_MAC_LABEL = "mac_label"

        fun start(context: Context, macLabel: String) {
            val intent = Intent(context.applicationContext, BluetoothForegroundService::class.java).apply {
                putExtra(EXTRA_MAC_LABEL, macLabel)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.applicationContext.startForegroundService(intent)
                } else {
                    context.applicationContext.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, BluetoothForegroundService::class.java)
                )
            }
        }
    }
}
