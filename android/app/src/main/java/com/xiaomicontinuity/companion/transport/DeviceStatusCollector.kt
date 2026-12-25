package com.xiaomicontinuity.companion.transport

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings

data class DeviceStatusSnapshot(
    val batteryLevel: Int?,
    val isCharging: Boolean?,
    val bluetoothEnabled: Boolean?,
    val networkType: String
)

/**
 * 采集手机电量、充电状态、蓝牙开关与当前网络类型，不申请任何高危权限。
 */
object DeviceStatusCollector {

    /**
     * 优先读取用户在系统设置中自定义的友好设备名（如 "Xiaomi 14" / "我的手机"），
     * 避免直接暴露生硬的内部型号代号（如 "23127PN0CC"）；读不到时回退到品牌+型号。
     */
    fun friendlyDeviceName(context: Context): String {
        val appCtx = context.applicationContext
        val globalName = runCatching {
            Settings.Global.getString(appCtx.contentResolver, Settings.Global.DEVICE_NAME)?.trim()
        }.getOrNull()
        if (!globalName.isNullOrBlank()) return globalName

        val btName = runCatching {
            Settings.Secure.getString(appCtx.contentResolver, "bluetooth_name")?.trim()
        }.getOrNull()
        if (!btName.isNullOrBlank()) return btName

        return "${Build.MANUFACTURER} ${Build.MODEL}".trim()
    }

    fun collect(context: Context): DeviceStatusSnapshot {
        val appCtx = context.applicationContext
        val (batteryLevel, isCharging) = readBattery(appCtx)
        val bluetoothEnabled = readBluetoothEnabled(appCtx)
        val networkType = readNetworkType(appCtx)
        return DeviceStatusSnapshot(
            batteryLevel = batteryLevel,
            isCharging = isCharging,
            bluetoothEnabled = bluetoothEnabled,
            networkType = networkType
        )
    }

    fun isLanReachableNetwork(context: Context): Boolean {
        val type = readNetworkType(context.applicationContext)
        return type == "wifi" || type == "tailscale"
    }

    private fun readBattery(context: Context): Pair<Int?, Boolean?> {
        return runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return@runCatching (null to null)
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val pct = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else null
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            pct to charging
        }.getOrDefault(null to null)
    }

    private fun readBluetoothEnabled(context: Context): Boolean? {
        return runCatching {
            val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            manager?.adapter?.isEnabled
        }.getOrNull()
    }

    private fun readNetworkType(context: Context): String {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching "none"
            val network = cm.activeNetwork ?: return@runCatching "none"
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching "none"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "tailscale"
                BluetoothRfcommClient.isConnected.value -> "bluetooth"
                else -> "none"
            }
        }.getOrDefault(if (BluetoothRfcommClient.isConnected.value) "bluetooth" else "none")
    }
}
