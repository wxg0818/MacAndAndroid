package com.xiaomicontinuity.companion.transport

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 透明无界面的极速剪贴板同步 Activity：
 * 1) 支持系统分享菜单（ACTION_SEND text/plain）直接把选中文本发往 Mac 剪贴板；
 * 2) 由快捷设置磁贴（ClipboardSyncTileService）拉起，在获得窗口焦点瞬间读取剪贴板（绕过 Android 10+ 后台限制）并推送到 Mac 后立即关闭。
 */
class ClipboardQuickSyncActivity : Activity() {

    private var handled = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!sharedText.isNullOrEmpty()) {
                handled = true
                sendAndFinish(sharedText)
            } else {
                Toast.makeText(this, "分享内容为空", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true

        val text = ClipboardSyncHelper.readCurrentClipboardText(this)
        if (text.isNullOrBlank()) {
            Toast.makeText(this, "手机剪贴板为空或非纯文本", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        sendAndFinish(text)
    }

    private fun sendAndFinish(text: String) {
        val appCtx = applicationContext
        scope.launch {
            val res = ClipboardSyncHelper.pushTextToMac(appCtx, text, force = true)
            withContext(Dispatchers.Main) {
                val msg = if (res.isSuccess) {
                    "已同步剪贴板到 Mac"
                } else {
                    "同步失败：${res.exceptionOrNull()?.message ?: "请检查连接"}"
                }
                Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }
}
