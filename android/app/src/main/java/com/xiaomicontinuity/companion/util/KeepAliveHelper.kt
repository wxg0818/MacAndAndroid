package com.xiaomicontinuity.companion.util

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * 后台存活与电池省电策略辅助工具：
 * - 检测系统 Doze 电池优化白名单状态
 * - 一键拉起系统原生「忽略电池优化」确认框
 * - 精准跳转各主流国产 ROM（小米 HyperOS/MIUI、华为/荣耀、OPPO/一加、vivo/iQOO 等）的省电策略与自启动管理页
 * - 任意跳转失败时自动降级到本应用系统详情页，避免崩溃或点击无响应
 */
object KeepAliveHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    /**
     * 一键弹出系统原生「忽略电池优化」确认弹窗；若被 ROM 拦截则依次降级到系统电池优化列表 / 应用详情页。
     */
    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(context: Context): String {
        val pkg = context.packageName
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$pkg")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, directIntent)) {
            return "已拉起系统电池优化豁免弹窗，请点击「允许」"
        }

        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, listIntent)) {
            return "已打开系统电池优化列表，请找到 AndroidToMac 设为「不优化」"
        }

        openAppDetails(context)
        return "已打开应用详情页，请在「省电策略 / 电池」中设为无限制"
    }

    /**
     * 跳转到当前 App 专属「省电策略 / 无限制」设置页：
     * - 小米 HyperOS / MIUI：直达本应用省电策略页（HiddenAppsConfigActivity）
     * - 系统原生单应用电池豁免弹窗（ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS）
     * - 兜底本应用系统详情页（绝不把用户丢到全机应用列表里翻找）
     */
    @SuppressLint("BatteryLife")
    fun openOemBatteryStrategy(context: Context): String {
        val brand = Build.MANUFACTURER.orEmpty().lowercase()
        val pkg = context.packageName
        val appLabel = runCatching {
            val info = context.applicationInfo
            context.packageManager.getApplicationLabel(info).toString()
        }.getOrDefault("AndroidToMac")

        val candidates = mutableListOf<Pair<String, Intent>>()
        when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> {
                candidates += "miui.HiddenAppsConfigActivity" to Intent().apply {
                    component = ComponentName(
                        "com.miui.powerkeeper",
                        "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
                    )
                    putExtra("package_name", pkg)
                    putExtra("package_label", appLabel)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            brand.contains("huawei") || brand.contains("honor") -> {
                candidates += "huawei.HwPowerManagerActivity" to Intent().apply {
                    component = ComponentName(
                        "com.huawei.systemmanager",
                        "com.huawei.systemmanager.power.ui.HwPowerManagerActivity"
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme") -> {
                candidates += "coloros.PowerUsageModelActivity" to Intent().apply {
                    component = ComponentName(
                        "com.coloros.oppoguardelf",
                        "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity"
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            brand.contains("vivo") || brand.contains("iqoo") -> {
                candidates += "vivo.ExcessivePowerManagerActivity" to Intent().apply {
                    component = ComponentName(
                        "com.vivo.abe",
                        "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity"
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }

        for ((tag, intent) in candidates) {
            if (tryStartActivityDirect(context, tag, intent)) {
                return "已跳转到本应用省电策略页，请选择「无限制」"
            }
        }

        // 单应用级系统电池优化白名单弹窗（直接针对当前 APK）
        val directIgnoreIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$pkg")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivityDirect(context, "system.REQUEST_IGNORE_BATTERY", directIgnoreIntent)) {
            return "已拉起本应用电池优化豁免弹窗，请点击「允许」"
        }

        openAppDetails(context)
        return "已打开本应用详情页，请进入「省电策略 / 电池」选择无限制"
    }

    /**
     * 跳转到当前 App 专属「自启动 / 后台权限」管理页：
     * - 小米 HyperOS / MIUI 优先直达当前 App 专属权限编辑页（APP_PERM_EDITOR）与小米单应用详情页（ApplicationsDetailsActivity），
     *   避免丢进全机应用列表翻找；兜底打开当前 App 系统详情页。
     */
    fun openAutoStartSettings(context: Context): String {
        val brand = Build.MANUFACTURER.orEmpty().lowercase()
        val pkg = context.packageName
        val appLabel = runCatching {
            val info = context.applicationInfo
            context.packageManager.getApplicationLabel(info).toString()
        }.getOrDefault("AndroidToMac")

        val candidates = mutableListOf<Pair<String, Intent>>()
        when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> {
                candidates += "miui.APP_PERM_EDITOR" to Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    putExtra("extra_pkgname", pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                candidates += "miui.PermissionsEditorActivity" to Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    setClassName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.PermissionsEditorActivity"
                    )
                    putExtra("extra_pkgname", pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                candidates += "miui.AppPermissionsEditorActivity" to Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    setClassName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.AppPermissionsEditorActivity"
                    )
                    putExtra("extra_pkgname", pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                candidates += "miui.ApplicationsDetailsActivity" to Intent().apply {
                    component = ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.appmanager.ApplicationsDetailsActivity"
                    )
                    putExtra("package_name", pkg)
                    putExtra("package_label", appLabel)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            brand.contains("huawei") || brand.contains("honor") -> {
                candidates += "huawei.StartupNormalAppListActivity" to componentIntent(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                )
            }
            brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme") -> {
                candidates += "coloros.StartupAppListActivity" to componentIntent(
                    "com.coloros.safecenter",
                    "com.coloros.safecenter.permission.startup.StartupAppListActivity"
                )
            }
            brand.contains("vivo") || brand.contains("iqoo") -> {
                candidates += "vivo.BgStartUpManagerActivity" to componentIntent(
                    "com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
                )
            }
            brand.contains("meizu") -> {
                candidates += "meizu.SHOW_APPSEC" to Intent("com.meizu.safe.security.SHOW_APPSEC").apply {
                    putExtra("packageName", pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }

        for ((tag, intent) in candidates) {
            if (tryStartActivityDirect(context, tag, intent)) {
                return "已打开本应用权限与自启动页，请开启「自启动」"
            }
        }

        openAppDetails(context)
        return "已打开本应用详情页，请开启「自启动」权限"
    }

    fun openAppDetails(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryStartActivityDirect(context, "system.APP_DETAILS", intent)
    }

    private fun componentIntent(pkg: String, cls: String): Intent {
        return Intent().apply {
            component = ComponentName(pkg, cls)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * 直接尝试 startActivity，不再使用 resolveActivity() 做前置拦截（避免 Android 11+ 包可见性误杀厂商显式 Component Intent）。
     */
    private fun tryStartActivityDirect(context: Context, tag: String, intent: Intent): Boolean {
        return runCatching {
            context.startActivity(intent)
            AppLogger.log(context, "KeepAlive", "跳转成功 -> $tag")
            true
        }.onFailure { err ->
            AppLogger.log(context, "KeepAlive", "跳转跳过 [$tag]：${err.javaClass.simpleName}: ${err.message}")
        }.getOrDefault(false)
    }

    private fun tryStartActivity(context: Context, intent: Intent): Boolean {
        return tryStartActivityDirect(context, intent.action ?: intent.component?.shortClassName ?: "intent", intent)
    }
}
