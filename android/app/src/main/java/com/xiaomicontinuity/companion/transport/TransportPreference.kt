package com.xiaomicontinuity.companion.transport

/**
 * 用户可选的连接模式偏好（两档严格隔离）：
 * - WIFI_ONLY：仅使用局域网 TCP / Tailscale，不启用蓝牙连接
 * - BLUETOOTH_ONLY：仅使用经典蓝牙 RFCOMM 无网直连，不监听局域网端口
 */
enum class TransportMode(val wireValue: String, val displayName: String, val description: String) {
    WIFI_ONLY("wifi_only", "局域网 Wi-Fi", "仅走 Wi-Fi / Tailscale 局域网，不占用蓝牙通道"),
    BLUETOOTH_ONLY("bluetooth_only", "蓝牙直连", "仅走经典蓝牙 RFCOMM 无网直连，不占用局域网端口");

    companion object {
        fun fromWire(raw: String?): TransportMode {
            // 兼容旧版 "auto" 配置，统一迁移为局域网 Wi-Fi 模式
            return entries.firstOrNull { it.wireValue == raw } ?: WIFI_ONLY
        }
    }
}

enum class ActiveTransport(val wireValue: String, val label: String) {
    NONE("none", "未连接"),
    WIFI("wifi", "Wi-Fi 直连"),
    TAILSCALE("tailscale", "Tailscale"),
    BLUETOOTH("bluetooth", "蓝牙直连")
}
