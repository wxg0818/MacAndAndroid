package com.xiaomicontinuity.companion.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.xiaomicontinuity.companion.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本地运行日志与诊断工具：
 * - 持久化写入 `getExternalFilesDir("logs")/android-to-mac.log`（免存储权限，自动 512KB 滚动截断）；
 * - 同步输出到 Android Logcat（Tag: AndroidToMac）；
 * - 支持导出副本到公共目录 `Download/AndroidToMac/`，或通过 FileProvider 调起系统应用打开/分享，
 *   也可直接交给 FileTransferManager 一键发送到 Mac 进行解析。
 */
object AppLogger {
    private const val LOG_TAG = "AndroidToMac"
    private const val LOG_DIR_NAME = "logs"
    private const val LOG_FILE_NAME = "android-to-mac.log"
    private const val MAX_FILE_BYTES = 512 * 1024L
    private const val KEEP_BYTES = 256 * 1024

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val exportNameFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    /** 开发阶段开启（Debug），线上发布版本（Release）自动关闭，避免落盘与暴露诊断日志。 */
    val isEnabled: Boolean
        get() = BuildConfig.ENABLE_DEV_LOGS

    fun logFile(context: Context): File {
        val baseDir = context.applicationContext.getExternalFilesDir(LOG_DIR_NAME)
            ?: File(context.applicationContext.filesDir, LOG_DIR_NAME)
        if (!baseDir.exists()) {
            baseDir.mkdirs()
        }
        return File(baseDir, LOG_FILE_NAME)
    }

    fun log(context: Context, module: String, message: String, throwable: Throwable? = null) {
        if (!isEnabled) return
        val ts = synchronized(timeFormat) { timeFormat.format(Date()) }
        val suffix = if (throwable != null) {
            " | err=${throwable.javaClass.simpleName}: ${throwable.message}"
        } else {
            ""
        }
        val line = "[$ts] [$module] $message$suffix"

        if (throwable != null) {
            Log.w(LOG_TAG, line, throwable)
        } else {
            Log.i(LOG_TAG, line)
        }

        synchronized(lock) {
            runCatching {
                val file = logFile(context)
                file.appendText(line + "\n", Charsets.UTF_8)
                trimIfNeeded(file)
            }
        }
    }

    fun readRecentLines(context: Context, maxLines: Int = 80): List<String> {
        synchronized(lock) {
            return runCatching {
                val file = logFile(context)
                if (!file.exists()) return emptyList()
                val all = file.readLines(Charsets.UTF_8)
                if (all.size <= maxLines) all else all.takeLast(maxLines)
            }.getOrDefault(emptyList())
        }
    }

    fun readAllText(context: Context): String {
        synchronized(lock) {
            return runCatching {
                val file = logFile(context)
                if (!file.exists()) "" else file.readText(Charsets.UTF_8)
            }.getOrDefault("")
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            runCatching {
                val file = logFile(context)
                if (file.exists()) {
                    file.writeText("", Charsets.UTF_8)
                }
            }
        }
        log(context, "Logger", "日志已清空")
    }

    fun fileUri(context: Context): Uri {
        val appCtx = context.applicationContext
        val file = logFile(appCtx)
        if (!file.exists()) {
            file.writeText("", Charsets.UTF_8)
        }
        return FileProvider.getUriForFile(
            appCtx,
            "${appCtx.packageName}.fileprovider",
            file
        )
    }

    /**
     * 导出日志文件到公共目录 `Download/AndroidToMac/`，方便在小米「文件管理」直接查看。
     */
    fun exportToDownloads(context: Context): Result<String> = runCatching {
        val appCtx = context.applicationContext
        val src = logFile(appCtx)
        if (!src.exists() || src.length() == 0L) {
            error("当前暂无日志内容")
        }
        val stamp = synchronized(exportNameFormat) { exportNameFormat.format(Date()) }
        val exportName = "android-to-mac-$stamp.log"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, exportName)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/AndroidToMac")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = appCtx.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("无法创建下载目录日志文件")
            resolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { input -> input.copyTo(out) }
            } ?: error("无法写入日志文件")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            "Download/AndroidToMac/$exportName"
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "AndroidToMac"
            )
            dir.mkdirs()
            val dst = File(dir, exportName)
            src.copyTo(dst, overwrite = true)
            dst.absolutePath
        }
    }

    fun buildOpenLogIntent(context: Context): Intent {
        val uri = fileUri(context)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "text/plain")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun trimIfNeeded(file: File) {
        if (file.length() <= MAX_FILE_BYTES) return
        val bytes = file.readBytes()
        val start = (bytes.size - KEEP_BYTES).coerceAtLeast(0)
        // 尽量从换行符之后截断，避免首行乱码
        var newlineOffset = start
        while (newlineOffset < bytes.size && bytes[newlineOffset] != '\n'.code.toByte()) {
            newlineOffset++
        }
        val sliceStart = if (newlineOffset + 1 < bytes.size) newlineOffset + 1 else start
        file.writeBytes(bytes.copyOfRange(sliceStart, bytes.size))
    }
}
