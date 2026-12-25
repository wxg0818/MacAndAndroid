package com.xiaomicontinuity.companion.transport

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.UUID

/**
 * 持久化本机设备 ID、上次配对的 Mac 信息、鉴权 Token 以及通知转发总开关。
 * 这样即便 MainActivity 退到后台，NotificationListenerService 也能独立读取配置并把新通知直发给 Mac。
 */
class ConnectionStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("xiaomi_continuity_connection", Context.MODE_PRIVATE)

    data class RememberedMac(
        val ipAddress: String,
        val label: String,
        val authToken: String?
    )

    data class RememberedBluetoothMac(
        val address: String,
        val label: String,
        val authToken: String?
    )

    fun deviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun remember(ipAddress: String, label: String, authToken: String?) {
        val editor = prefs.edit()
            .putString(KEY_IP, ipAddress)
            .putString(KEY_LABEL, label)
        if (!authToken.isNullOrBlank()) {
            editor.putString(KEY_TOKEN, authToken)
            editor.putString(tokenKeyForIp(ipAddress), authToken)
            // Mac 端 TrustStore 对同一 deviceId 仅保存一份全局 Token，Wi-Fi 重新配对后同步刷新蓝牙侧缓存
            prefs.getString(KEY_BT_ADDRESS, null)?.takeIf { it.isNotBlank() }?.let { btAddr ->
                editor.putString(tokenKeyForBt(btAddr), authToken)
            }
        }
        editor.apply()
    }

    fun tokenForIp(ipAddress: String): String? {
        return prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
            ?: prefs.getString(tokenKeyForIp(ipAddress), null)?.takeIf { it.isNotBlank() }
    }

    fun clearTokenForIp(ipAddress: String) {
        val editor = prefs.edit().remove(tokenKeyForIp(ipAddress))
        if (prefs.getString(KEY_IP, null) == ipAddress) {
            editor.remove(KEY_TOKEN)
        }
        editor.apply()
    }

    fun clearAuthToken(btAddress: String? = null) {
        val editor = prefs.edit().remove(KEY_TOKEN)
        if (!btAddress.isNullOrBlank()) {
            editor.remove(tokenKeyForBt(btAddress))
        }
        prefs.getString(KEY_BT_ADDRESS, null)?.takeIf { it.isNotBlank() }?.let { savedBt ->
            editor.remove(tokenKeyForBt(savedBt))
        }
        prefs.getString(KEY_IP, null)?.takeIf { it.isNotBlank() }?.let { savedIp ->
            editor.remove(tokenKeyForIp(savedIp))
        }
        editor.apply()
    }

    fun lastConnected(): RememberedMac? {
        val ip = prefs.getString(KEY_IP, null) ?: return null
        val label = prefs.getString(KEY_LABEL, ip) ?: ip
        val token = tokenForIp(ip)
        return RememberedMac(ipAddress = ip, label = label, authToken = token)
    }

    fun rememberBluetooth(btAddress: String, label: String, authToken: String?) {
        val editor = prefs.edit()
            .putString(KEY_BT_ADDRESS, btAddress)
            .putString(KEY_BT_LABEL, label)
        if (!authToken.isNullOrBlank()) {
            editor.putString(KEY_TOKEN, authToken)
            editor.putString(tokenKeyForBt(btAddress), authToken)
            // 同步刷新局域网侧缓存，避免切回 Wi-Fi 后拿到过期 Token
            prefs.getString(KEY_IP, null)?.takeIf { it.isNotBlank() }?.let { savedIp ->
                editor.putString(tokenKeyForIp(savedIp), authToken)
            }
        }
        editor.apply()
    }

    fun tokenForBluetooth(btAddress: String): String? {
        return prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
            ?: prefs.getString(tokenKeyForBt(btAddress), null)?.takeIf { it.isNotBlank() }
    }

    fun lastBluetoothMac(): RememberedBluetoothMac? {
        val addr = prefs.getString(KEY_BT_ADDRESS, null) ?: return null
        val label = prefs.getString(KEY_BT_LABEL, addr) ?: addr
        return RememberedBluetoothMac(
            address = addr,
            label = label,
            authToken = tokenForBluetooth(addr)
        )
    }

    fun activeAuthToken(): String? {
        return prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
            ?: lastConnected()?.authToken?.takeIf { it.isNotBlank() }
            ?: lastBluetoothMac()?.authToken?.takeIf { it.isNotBlank() }
    }

    fun transportMode(): TransportMode {
        return TransportMode.fromWire(prefs.getString(KEY_TRANSPORT_MODE, TransportMode.WIFI_ONLY.wireValue))
    }

    fun setTransportMode(mode: TransportMode) {
        prefs.edit().putString(KEY_TRANSPORT_MODE, mode.wireValue).apply()
    }

    fun isNotificationForwardEnabled(): Boolean {
        return prefs.getBoolean(KEY_NOTIFY_FORWARD, false)
    }

    fun setNotificationForwardEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NOTIFY_FORWARD, enabled).apply()
    }

    fun isSmsDirectForwardEnabled(): Boolean {
        return prefs.getBoolean(KEY_SMS_DIRECT_FORWARD, true)
    }

    fun setSmsDirectForwardEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SMS_DIRECT_FORWARD, enabled).apply()
    }

    fun clear() {
        prefs.edit()
            .remove(KEY_IP)
            .remove(KEY_LABEL)
            .remove(KEY_TOKEN)
            .apply()
    }

    private fun tokenKeyForIp(ip: String): String = "mac_token_$ip"
    private fun tokenKeyForBt(btAddress: String): String = "mac_bt_token_$btAddress"

    companion object {
        private const val KEY_DEVICE_ID = "local_device_id"
        private const val KEY_IP = "last_mac_ip"
        private const val KEY_LABEL = "last_mac_label"
        private const val KEY_TOKEN = "last_mac_token"
        private const val KEY_BT_ADDRESS = "last_mac_bt_address"
        private const val KEY_BT_LABEL = "last_mac_bt_label"
        private const val KEY_TRANSPORT_MODE = "transport_mode"
        private const val KEY_NOTIFY_FORWARD = "notify_forward_enabled"
        private const val KEY_SMS_DIRECT_FORWARD = "sms_direct_forward_enabled"

        fun isNotificationListenerGranted(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            return enabled.contains(context.packageName)
        }

        fun isReadSmsPermissionGranted(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_SMS
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun isSmsPermissionGranted(context: Context): Boolean {
            val receiveGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECEIVE_SMS
            ) == PackageManager.PERMISSION_GRANTED
            return receiveGranted && isReadSmsPermissionGranted(context)
        }
    }
}
