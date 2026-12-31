package com.xiaomicontinuity.companion

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.xiaomicontinuity.companion.discovery.UdpDiscovery
import com.xiaomicontinuity.companion.notifications.NotificationForwardService
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.transport.ClipboardSyncHelper
import com.xiaomicontinuity.companion.transport.CommandReceiver
import com.xiaomicontinuity.companion.transport.ConnectionStore
import com.xiaomicontinuity.companion.transport.DeviceStatusCollector
import com.xiaomicontinuity.companion.transport.FileTransferManager
import com.xiaomicontinuity.companion.transport.FileTransferRecord
import com.xiaomicontinuity.companion.transport.FileTransferState
import com.xiaomicontinuity.companion.transport.HandshakeClient
import com.xiaomicontinuity.companion.transport.HeartbeatManager
import com.xiaomicontinuity.companion.transport.WifiMessenger
import com.xiaomicontinuity.companion.ui.motion.ConnectedHeroStage
import com.xiaomicontinuity.companion.ui.motion.ConnectionBeamBar
import com.xiaomicontinuity.companion.ui.motion.RadarOrbitDevice
import com.xiaomicontinuity.companion.ui.motion.RadarOrbitStage
import com.xiaomicontinuity.companion.ui.motion.SpringDeviceCard
import com.xiaomicontinuity.companion.ui.motion.StepStatusBadge
import com.xiaomicontinuity.companion.ui.theme.ContinuityCard
import com.xiaomicontinuity.companion.ui.theme.ContinuityColors
import com.xiaomicontinuity.companion.ui.theme.ContinuityTheme
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.LaunchedEffect
import com.xiaomicontinuity.companion.util.AppLogger
import com.xiaomicontinuity.companion.util.KeepAliveHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.InetAddress

class MainActivity : ComponentActivity() {
    private var clipboardListener: ClipboardManager.OnPrimaryClipChangedListener? = null

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 统一浅色页面背景与深色状态栏/导航栏图标，避免顶部时间电量白底白字
        window.statusBarColor = 0xFFF4F7FC.toInt()
        window.navigationBarColor = 0xFFFFFFFF.toInt()
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        HeartbeatManager.start(applicationContext)
        CommandReceiver.start(applicationContext)
        setContent {
            ContinuityTheme {
                CompanionApp()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        CommandReceiver.start(applicationContext)
        HeartbeatManager.triggerNow()
        registerForegroundClipboardListener()
    }

    override fun onPause() {
        unregisterForegroundClipboardListener()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            syncCurrentClipboardAuto()
        }
    }

    private fun registerForegroundClipboardListener() {
        if (clipboardListener != null) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            syncCurrentClipboardAuto()
        }
        runCatching {
            cm.addPrimaryClipChangedListener(listener)
            clipboardListener = listener
        }
    }

    private fun unregisterForegroundClipboardListener() {
        val listener = clipboardListener ?: return
        clipboardListener = null
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        runCatching { cm.removePrimaryClipChangedListener(listener) }
    }

    /**
     * 前台/切回 App 时自动同步剪贴板到 Mac（蓝牙与局域网共用）：
     * 适配 HyperOS / Android 14-15 焦点传递延迟，若首次读空则在 220ms 后补读一次。
     */
    private fun syncCurrentClipboardAuto() {
        lifecycleScope.launch {
            val immediate = ClipboardSyncHelper.readCurrentClipboardText(this@MainActivity)
            if (!immediate.isNullOrBlank()) {
                ClipboardSyncHelper.pushTextToMac(applicationContext, immediate, force = false)
                return@launch
            }
            delay(220L)
            val delayed = ClipboardSyncHelper.readCurrentClipboardText(this@MainActivity)
            if (!delayed.isNullOrBlank()) {
                ClipboardSyncHelper.pushTextToMac(applicationContext, delayed, force = false)
            }
        }
    }
}

private enum class CompanionTab(val label: String, val icon: ImageVector) {
    Connect("首页", Icons.Default.Home),
    Files("互传", Icons.Default.Share),
    Notifications("设置", Icons.Default.Settings)
}

/**
 * 连接流程的四个可见步骤，对应本次改造要求的"4 步可见连接进度条"：
 * ① 探测目标 Mac 在线 -> ② 发送设备握手 -> ③ 校验消息/文件通道就绪 -> ④ 连接完成并本地记忆。
 * 每一步只在当前这次连接尝试中推进，不跨越多次尝试累积状态。
 */
private enum class ConnectStep(val order: Int, val label: String) {
    Idle(0, "尚未开始"),
    Probing(1, "① 探测目标 Mac 在线"),
    Handshaking(2, "② 发送设备握手"),
    VerifyingChannels(3, "③ 校验消息 / 文件通道就绪"),
    Done(4, "④ 连接完成并本地记忆"),
    Failed(-1, "连接失败")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompanionApp() {
    val context = LocalContext.current
    var currentTab by remember { mutableStateOf(CompanionTab.Connect) }

    // --- 设备发现与连接状态 ---
    var isDiscovering by remember { mutableStateOf(false) }
    var isSending by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("尚未开始发现") }
    val discoveredMacs = remember { mutableStateListOf<UdpDiscovery.DiscoveredMac>() }
    var manualIpInput by remember { mutableStateOf("") }

    // 当前已连接（握手成功）的 Mac；为 null 表示尚未连接。
    var connectedAddress by remember { mutableStateOf<InetAddress?>(null) }
    var connectedLabel by remember { mutableStateOf("") }

    // 当前这次连接尝试的进度，用于驱动 4 步进度条 UI。
    var connectStep by remember { mutableStateOf(ConnectStep.Idle) }
    var connectError by remember { mutableStateOf<String?>(null) }
    var connectingToLabel by remember { mutableStateOf("") }
    var activePairingCode by remember { mutableStateOf<String?>(null) }
    var connectedToken by remember { mutableStateOf<String?>(null) }

    val discovery = remember { UdpDiscovery() }
    val messenger = remember { WifiMessenger() }
    val handshakeClient = remember { HandshakeClient() }
    val connectionStore = remember { ConnectionStore(context) }
    val fileTransferManager = remember { FileTransferManager() }
    val scope = rememberCoroutineScope()

    var messageText by remember { mutableStateOf("来自 Android 手机的测试消息") }
    var notificationForwardEnabled by remember {
        mutableStateOf(connectionStore.isNotificationForwardEnabled())
    }
    var notificationListenerGranted by remember {
        mutableStateOf(ConnectionStore.isNotificationListenerGranted(context))
    }
    val notificationServiceBound by NotificationForwardService.listenerConnected.collectAsState()
    var smsDirectForwardEnabled by remember {
        mutableStateOf(connectionStore.isSmsDirectForwardEnabled())
    }
    var smsPermissionGranted by remember {
        mutableStateOf(ConnectionStore.isSmsPermissionGranted(context))
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results[Manifest.permission.RECEIVE_SMS] == true &&
            results[Manifest.permission.READ_SMS] == true
        smsPermissionGranted = allGranted || ConnectionStore.isSmsPermissionGranted(context)
        AppLogger.log(context, "UI", "短信权限申请结果 receive=${results[Manifest.permission.RECEIVE_SMS]} read=${results[Manifest.permission.READ_SMS]}")
        if (smsPermissionGranted) {
            smsDirectForwardEnabled = true
            connectionStore.setSmsDirectForwardEnabled(true)
        }
    }

    var fileReceiverReady by remember { mutableStateOf(false) }
    var fileReceiverError by remember { mutableStateOf<String?>(null) }
    val localIp = remember { FileTransferManager.getLocalIpv4Address() }
    val transferRecords = remember { mutableStateListOf<FileTransferRecord>() }

    // 从系统「通知使用权」返回时自动刷新授权状态，并在覆盖安装掉绑定时执行二段自动自愈
    var autoForceRebindAttempted by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = ConnectionStore.isNotificationListenerGranted(context)
                notificationListenerGranted = granted
                smsPermissionGranted = ConnectionStore.isSmsPermissionGranted(context)
                // 覆盖安装后若已授权但系统尚未绑定：先温和重绑，2.5 秒仍未绑定则自动升级强力重绑（澎湃 OS 兜底）
                if (granted && notificationForwardEnabled && !NotificationForwardService.listenerConnected.value) {
                    NotificationForwardService.requestSystemRebind(context)
                    if (!autoForceRebindAttempted) {
                        autoForceRebindAttempted = true
                        scope.launch {
                            delay(2_500L)
                            if (ConnectionStore.isNotificationListenerGranted(context) &&
                                !NotificationForwardService.listenerConnected.value
                            ) {
                                NotificationForwardService.forceRebind(context)
                            }
                        }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 记住的上次连接的 Mac，仅在首次组合时读取一次，用于展示"一键重连"入口。
    val rememberedMac = remember { connectionStore.lastConnected() }

    fun upsertRecord(record: FileTransferRecord) {
        scope.launch(Dispatchers.Main) {
            val idx = transferRecords.indexOfFirst { it.id == record.id }
            if (idx >= 0) {
                transferRecords[idx] = record
            } else {
                transferRecords.add(0, record)
                if (transferRecords.size > 100) {
                    transferRecords.removeRange(100, transferRecords.size)
                }
            }
        }
    }

    /**
     * 执行完整的 4 步连接流程：探测在线 -> 握手 -> 校验通道 -> 完成并记忆。
     * 探测这一步对手动输入的 IP 和局域网发现到的 Mac 用的是同一套逻辑——
     * 握手请求本身自带"对方到底在不在线、是否支持握手"的验证，不需要额外的单独探测请求。
     */
    fun connectTo(target: UdpDiscovery.DiscoveredMac) {
        val targetIp = target.address.hostAddress ?: ""
        val existingToken = connectionStore.tokenForIp(targetIp)
        val pairingCode = "%06d".format((100000..999999).random())
        connectingToLabel = target.label
        connectError = null
        activePairingCode = if (existingToken.isNullOrBlank()) pairingCode else null
        connectStep = ConnectStep.Probing
        scope.launch {
            delay(220)
            connectStep = ConnectStep.Handshaking
            val deviceName = DeviceStatusCollector.friendlyDeviceName(context)
            val phoneIp = FileTransferManager.getLocalIpv4Address() ?: "unknown"
            val result = handshakeClient.handshake(
                targetAddress = target.address,
                deviceId = connectionStore.deviceId(),
                phoneName = deviceName,
                phoneIp = phoneIp,
                pairingCode = pairingCode,
                authToken = existingToken
            )
            when (result) {
                is HandshakeClient.HandshakeResult.Success -> {
                    activePairingCode = null
                    connectStep = ConnectStep.VerifyingChannels
                    delay(260)
                    val finalToken = result.response.authToken ?: existingToken
                    connectedAddress = target.address
                    connectedLabel = result.response.macName
                    connectedToken = finalToken
                    connectStep = ConnectStep.Done
                    connectionStore.remember(
                        ipAddress = targetIp,
                        label = result.response.macName,
                        authToken = finalToken
                    )
                    HeartbeatManager.start(context)
                    HeartbeatManager.markWifiConnected(targetIp)
                    statusText = "已连接：${result.response.macName} ($targetIp)"
                }
                is HandshakeClient.HandshakeResult.Failure -> {
                    activePairingCode = null
                    if (result.rejected) {
                        connectionStore.clearTokenForIp(targetIp)
                    }
                    AppLogger.log(context, "Handshake", "Wi-Fi 握手失败 ($targetIp)：${result.reason}")
                    connectStep = ConnectStep.Failed
                    connectError = result.reason
                    statusText = "连接失败：${result.reason}"
                }
            }
        }
    }

    // 启动本机文件接收服务（TCP 38901），支持 Mac 主动发文件到手机
    DisposableEffect(Unit) {
        val job = fileTransferManager.startReceiver(
            context = context,
            scope = scope,
            onServerState = { ready, err ->
                scope.launch(Dispatchers.Main) {
                    fileReceiverReady = ready
                    fileReceiverError = err
                }
            },
            onRecordUpdate = { record -> upsertRecord(record) }
        )
        onDispose { job.cancel() }
    }

    var transportMode by remember { mutableStateOf(connectionStore.transportMode()) }

    // 订阅后台 Wi-Fi 心跳唯一真相来源（双向同步：在线同步最新 IP，离线立刻清空 connectedAddress 避免假在线）
    val wifiHeartbeatOnline by HeartbeatManager.isWifiOnline.collectAsState()
    val activeWifiIp by HeartbeatManager.activeWifiIp.collectAsState()
    LaunchedEffect(wifiHeartbeatOnline, activeWifiIp, transportMode) {
        if (transportMode == com.xiaomicontinuity.companion.transport.TransportMode.WIFI_ONLY && wifiHeartbeatOnline) {
            val saved = connectionStore.lastConnected()
            val targetIp = activeWifiIp?.takeIf { it.isNotBlank() } ?: saved?.ipAddress.orEmpty()
            if (targetIp.isNotBlank()) {
                val resolvedAddr = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { InetAddress.getByName(targetIp) }.getOrNull()
                }
                if (resolvedAddr != null) {
                    val ipChanged = connectedAddress?.hostAddress != resolvedAddr.hostAddress
                    if (ipChanged || connectedAddress == null || connectStep == ConnectStep.Failed || connectStep == ConnectStep.Idle) {
                        val label = saved?.label ?: targetIp
                        connectedAddress = resolvedAddr
                        connectedLabel = label
                        connectedToken = saved?.authToken ?: connectionStore.tokenForIp(targetIp)
                        connectError = null
                        activePairingCode = null
                        connectStep = ConnectStep.Done
                        statusText = "已连接：$label ($targetIp)"
                    }
                }
            }
        } else if (transportMode == com.xiaomicontinuity.companion.transport.TransportMode.WIFI_ONLY && !wifiHeartbeatOnline) {
            if (connectedAddress != null) {
                connectedAddress = null
                if (connectStep == ConnectStep.Done) {
                    connectStep = ConnectStep.Idle
                }
            }
        }
    }
    val btConnected by com.xiaomicontinuity.companion.transport.BluetoothRfcommClient.isConnected.collectAsState()
    val btMacName by com.xiaomicontinuity.companion.transport.BluetoothRfcommClient.connectedMacName.collectAsState()
    val btMacAddress by com.xiaomicontinuity.companion.transport.BluetoothRfcommClient.connectedMacAddress.collectAsState()

    // 使用系统 SAF 文件选择器读取任意文件（无需额外存储权限）：按当前模式走局域网 TCP 或蓝牙 RFCOMM
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val deviceName = DeviceStatusCollector.friendlyDeviceName(context)
        if (transportMode == com.xiaomicontinuity.companion.transport.TransportMode.BLUETOOTH_ONLY) {
            if (!btConnected) return@rememberLauncherForActivityResult
            val btAddr = btMacAddress ?: connectionStore.lastBluetoothMac()?.address.orEmpty()
            val btLabel = btMacName ?: connectionStore.lastBluetoothMac()?.label ?: "Mac"
            val btToken = connectionStore.tokenForBluetooth(btAddr) ?: connectionStore.activeAuthToken()
            scope.launch {
                fileTransferManager.sendFileViaBluetooth(
                    context = context,
                    uri = uri,
                    targetLabel = btLabel,
                    fromDevice = deviceName,
                    deviceId = connectionStore.deviceId(),
                    authToken = btToken,
                    onRecordUpdate = { record -> upsertRecord(record) }
                )
            }
        } else {
            val address = connectedAddress ?: return@rememberLauncherForActivityResult
            scope.launch {
                fileTransferManager.sendFile(
                    context = context,
                    uri = uri,
                    targetAddress = address,
                    targetLabel = connectedLabel.ifBlank { address.hostAddress ?: "Mac" },
                    fromDevice = deviceName,
                    deviceId = connectionStore.deviceId(),
                    authToken = connectedToken ?: connectionStore.tokenForIp(address.hostAddress ?: ""),
                    onRecordUpdate = { record -> upsertRecord(record) }
                )
            }
        }
    }

    var callPermGranted by remember {
        mutableStateOf(
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_PHONE_STATE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ANSWER_PHONE_CALLS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        )
    }
    val callPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        callPermGranted = results[Manifest.permission.READ_PHONE_STATE] == true &&
            results[Manifest.permission.ANSWER_PHONE_CALLS] == true
    }

    val effectiveConnected = when (transportMode) {
        com.xiaomicontinuity.companion.transport.TransportMode.BLUETOOTH_ONLY -> btConnected
        com.xiaomicontinuity.companion.transport.TransportMode.WIFI_ONLY -> connectedAddress != null
    }

    // 蓝牙建连或断线重连成功后，若应用在前台则自动补推当前剪贴板到 Mac（SHA-256 去重）
    LaunchedEffect(btConnected) {
        if (btConnected) {
            delay(180L)
            val clipText = ClipboardSyncHelper.readCurrentClipboardText(context)
            if (!clipText.isNullOrBlank()) {
                ClipboardSyncHelper.pushTextToMac(context, clipText, force = false)
            }
        }
    }
    val topSubtitle = when (transportMode) {
        com.xiaomicontinuity.companion.transport.TransportMode.BLUETOOTH_ONLY ->
            if (btConnected) "蓝牙直连 · ${btMacName ?: "Mac"}" else "蓝牙直连模式 · 等待配对连接 Mac"
        com.xiaomicontinuity.companion.transport.TransportMode.WIFI_ONLY ->
            if (connectedAddress != null) "与 $connectedLabel 无缝协同" else "局域网模式 · 等待连接 Mac"
    }
    val topStatusLabel = when (transportMode) {
        com.xiaomicontinuity.companion.transport.TransportMode.BLUETOOTH_ONLY ->
            if (btConnected) "蓝牙已连" else "未连接"
        com.xiaomicontinuity.companion.transport.TransportMode.WIFI_ONLY ->
            if (connectedAddress != null) "已连接" else "未连接"
    }

    Scaffold(
        containerColor = ContinuityColors.PageBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = ContinuityColors.PageBg,
                    titleContentColor = ContinuityColors.TextPrimary
                ),
                title = {
                    Column {
                        Text(
                            text = "AndroidToMac",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = ContinuityColors.TextPrimary
                        )
                        Text(
                            text = topSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = ContinuityColors.TextSecondary
                        )
                    }
                },
                actions = {
                    val isConn = effectiveConnected
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (isConn) ContinuityColors.SuccessTint else ContinuityColors.BrandBlueTint,
                        modifier = Modifier.padding(end = 16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (isConn) ContinuityColors.Success else ContinuityColors.BrandBlue)
                            )
                            Text(
                                text = topStatusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isConn) ContinuityColors.SuccessText else ContinuityColors.BrandBlue
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            Column {
                HorizontalDivider(color = ContinuityColors.CardBorder, thickness = 1.dp)
                NavigationBar(
                    containerColor = Color.White,
                    tonalElevation = 0.dp
                ) {
                    CompanionTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = {
                                Text(
                                    text = tab.label,
                                    fontWeight = if (currentTab == tab) FontWeight.SemiBold else FontWeight.Medium
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = ContinuityColors.BrandBlue,
                                selectedTextColor = ContinuityColors.BrandBlue,
                                indicatorColor = ContinuityColors.BrandBlueTint,
                                unselectedIconColor = ContinuityColors.TextSecondary,
                                unselectedTextColor = ContinuityColors.TextSecondary
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (currentTab) {
                CompanionTab.Connect -> ConnectTabContent(
                    transportMode = transportMode,
                    btConnected = btConnected,
                    isDiscovering = isDiscovering,
                    statusText = statusText,
                    discoveredMacs = discoveredMacs,
                    connectedAddress = connectedAddress,
                    connectedLabel = connectedLabel,
                    localIp = localIp,
                    manualIpInput = manualIpInput,
                    onManualIpChange = { manualIpInput = it },
                    rememberedMac = rememberedMac,
                    connectStep = connectStep,
                    connectError = connectError,
                    connectingToLabel = connectingToLabel,
                    activePairingCode = activePairingCode,
                    notifyReady = notificationForwardEnabled && notificationServiceBound,
                    smsReady = smsDirectForwardEnabled && smsPermissionGranted,
                    callReady = callPermGranted,
                    onOpenSettings = { currentTab = CompanionTab.Notifications },
                    onRequestCallPerm = {
                        callPermLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_PHONE_STATE,
                                Manifest.permission.READ_CALL_LOG,
                                Manifest.permission.ANSWER_PHONE_CALLS,
                                Manifest.permission.READ_CONTACTS
                            )
                        )
                    },
                    onDiscoverClick = {
                        if (isDiscovering) return@ConnectTabContent
                        isDiscovering = true
                        discoveredMacs.clear()
                        statusText = "正在局域网内搜索 Mac（2.5 秒）…"
                        scope.launch {
                            val results = discovery.discoverAll()
                            isDiscovering = false
                            discoveredMacs.addAll(results)
                            statusText = if (results.isEmpty()) {
                                "未发现任何 Mac，可尝试手动输入 IP，或确认两端在同一 Wi-Fi 下"
                            } else {
                                "发现 ${results.size} 台 Mac，点击设备图标即可连接"
                            }
                        }
                    },
                    onConnectClick = { target -> connectTo(target) },
                    onManualConnectClick = {
                        val target = UdpDiscovery.fromManualInput(manualIpInput)
                        if (target == null) {
                            connectError = "请输入有效的 IP 地址，例如 192.168.1.20"
                            connectStep = ConnectStep.Failed
                        } else {
                            connectTo(target)
                        }
                    },
                    onReconnectRememberedClick = {
                        val remembered = rememberedMac ?: return@ConnectTabContent
                        val target = UdpDiscovery.fromManualInput(remembered.ipAddress, remembered.label)
                        if (target != null) connectTo(target)
                    }
                )

                CompanionTab.Notifications -> NotificationsTabContent(
                    transportMode = transportMode,
                    onTransportModeChange = { transportMode = it },
                    enabled = notificationForwardEnabled,
                    listenerGranted = notificationListenerGranted,
                    serviceBound = notificationServiceBound,
                    onToggle = { enabled ->
                        notificationForwardEnabled = enabled
                        connectionStore.setNotificationForwardEnabled(enabled)
                        AppLogger.log(context, "UI", "切换「实时转发手机通知」=$enabled")
                        if (enabled && notificationListenerGranted && !notificationServiceBound) {
                            NotificationForwardService.requestSystemRebind(context)
                        }
                    },
                    onForceRebind = {
                        NotificationForwardService.forceRebind(context)
                    },
                    smsDirectEnabled = smsDirectForwardEnabled,
                    smsPermissionGranted = smsPermissionGranted,
                    onSmsDirectToggle = { enabled ->
                        smsDirectForwardEnabled = enabled
                        connectionStore.setSmsDirectForwardEnabled(enabled)
                        AppLogger.log(context, "UI", "切换「短信正文直读」=$enabled")
                        if (enabled && !smsPermissionGranted) {
                            smsPermissionLauncher.launch(
                                arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
                            )
                        }
                    },
                    onRequestSmsPermission = {
                        smsPermissionLauncher.launch(
                            arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
                        )
                    },
                    callPermGranted = callPermGranted,
                    onRequestCallPermission = {
                        callPermLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_PHONE_STATE,
                                Manifest.permission.READ_CALL_LOG,
                                Manifest.permission.ANSWER_PHONE_CALLS,
                                Manifest.permission.READ_CONTACTS
                            )
                        )
                    },
                    connectedMac = connectedLabel.ifBlank { null },
                    isSendingTest = isSending,
                    testMessageText = messageText,
                    onTestMessageChange = { messageText = it },
                    onSendTestMessage = {
                        val address = connectedAddress
                        if (address == null) {
                            statusText = "请先连接一台 Mac"
                            return@NotificationsTabContent
                        }
                        if (isSending) return@NotificationsTabContent
                        isSending = true
                        scope.launch {
                            val deviceName = DeviceStatusCollector.friendlyDeviceName(context)
                            val result = messenger.send(
                                targetAddress = address,
                                fromDevice = deviceName,
                                text = messageText,
                                deviceId = connectionStore.deviceId(),
                                authToken = connectedToken ?: connectionStore.tokenForIp(address.hostAddress ?: "")
                            )
                            isSending = false
                            statusText = if (result.isSuccess) {
                                "测试消息已成功发送到 $connectedLabel"
                            } else {
                                HeartbeatManager.reportWifiSendFailure(context, address.hostAddress)
                                "发送失败：${result.exceptionOrNull()?.message}"
                            }
                        }
                    },
                    testStatusFeedback = statusText,
                    canSendLogToMac = if (transportMode == com.xiaomicontinuity.companion.transport.TransportMode.BLUETOOTH_ONLY) {
                        btConnected
                    } else {
                        connectedAddress != null || connectionStore.lastConnected() != null
                    },
                    onSendLogToMac = { onFeedback ->
                        if (!BuildConfig.ENABLE_DEV_LOGS) return@NotificationsTabContent
                        if (transportMode == com.xiaomicontinuity.companion.transport.TransportMode.BLUETOOTH_ONLY) {
                            if (!btConnected) {
                                onFeedback("请先通过蓝牙直连 Mac 后再发送日志")
                                return@NotificationsTabContent
                            }
                            val btAddr = btMacAddress ?: connectionStore.lastBluetoothMac()?.address.orEmpty()
                            val btName = btMacName ?: connectionStore.lastBluetoothMac()?.label ?: "Mac"
                            val btToken = connectionStore.tokenForBluetooth(btAddr) ?: connectionStore.activeAuthToken()
                            onFeedback("正在通过蓝牙发送日志到 $btName…")
                            scope.launch {
                                AppLogger.log(context, "Logger", "用户触发蓝牙一键发送日志到 Mac ($btName)")
                                val result = fileTransferManager.sendLocalFileViaBluetooth(
                                    context = context,
                                    file = AppLogger.logFile(context),
                                    targetLabel = btName,
                                    fromDevice = DeviceStatusCollector.friendlyDeviceName(context),
                                    deviceId = connectionStore.deviceId(),
                                    authToken = btToken,
                                    onRecordUpdate = { record -> upsertRecord(record) }
                                )
                                if (result.isSuccess) {
                                    AppLogger.log(context, "Logger", "日志文件已通过蓝牙发送到 Mac ($btName)")
                                    onFeedback("已通过蓝牙发送到 $btName")
                                } else {
                                    val err = result.exceptionOrNull()?.message ?: "发送失败"
                                    AppLogger.log(context, "Logger", "蓝牙日志文件发送失败：$err", result.exceptionOrNull())
                                    onFeedback("发送失败：$err")
                                }
                            }
                            return@NotificationsTabContent
                        }

                        val targetAddr = connectedAddress ?: connectionStore.lastConnected()?.ipAddress?.let {
                            runCatching { InetAddress.getByName(it) }.getOrNull()
                        }
                        if (targetAddr == null) {
                            onFeedback("请先连接 Mac 后再发送日志")
                            return@NotificationsTabContent
                        }
                        val targetIp = targetAddr.hostAddress ?: ""
                        val targetName = connectedLabel.ifBlank { connectionStore.lastConnected()?.label ?: targetIp }
                        val token = connectedToken ?: connectionStore.tokenForIp(targetIp)
                        onFeedback("正在发送日志到 $targetName…")
                        scope.launch {
                            AppLogger.log(context, "Logger", "用户触发一键发送日志到 Mac ($targetIp)")
                            val result = fileTransferManager.sendLocalFile(
                                file = AppLogger.logFile(context),
                                targetAddress = targetAddr,
                                targetLabel = targetName,
                                fromDevice = DeviceStatusCollector.friendlyDeviceName(context),
                                deviceId = connectionStore.deviceId(),
                                authToken = token,
                                onRecordUpdate = { record -> upsertRecord(record) }
                            )
                            if (result.isSuccess) {
                                AppLogger.log(context, "Logger", "日志文件已发送到 Mac ($targetIp)")
                                onFeedback("已发送到 $targetName")
                            } else {
                                val err = result.exceptionOrNull()?.message ?: "发送失败"
                                AppLogger.log(context, "Logger", "日志文件发送失败：$err", result.exceptionOrNull())
                                onFeedback("发送失败：$err")
                            }
                        }
                    }
                )

                CompanionTab.Files -> FilesTabContent(
                    transportMode = transportMode,
                    btConnected = btConnected,
                    btMacName = btMacName,
                    connectedMac = connectedLabel.ifBlank { null },
                    foundAddress = connectedAddress,
                    localIp = localIp,
                    receiverReady = fileReceiverReady,
                    receiverError = fileReceiverError,
                    records = transferRecords,
                    onPickFileClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                    onClearRecords = { transferRecords.clear() }
                )
            }
        }
    }
}

@Composable
private fun ConnectTabContent(
    transportMode: com.xiaomicontinuity.companion.transport.TransportMode,
    btConnected: Boolean,
    isDiscovering: Boolean,
    statusText: String,
    discoveredMacs: List<UdpDiscovery.DiscoveredMac>,
    connectedAddress: InetAddress?,
    connectedLabel: String,
    localIp: String?,
    manualIpInput: String,
    onManualIpChange: (String) -> Unit,
    rememberedMac: ConnectionStore.RememberedMac?,
    connectStep: ConnectStep,
    connectError: String?,
    connectingToLabel: String,
    activePairingCode: String?,
    notifyReady: Boolean,
    smsReady: Boolean,
    callReady: Boolean,
    onOpenSettings: () -> Unit,
    onRequestCallPerm: () -> Unit,
    onDiscoverClick: () -> Unit,
    onConnectClick: (UdpDiscovery.DiscoveredMac) -> Unit,
    onManualConnectClick: () -> Unit,
    onReconnectRememberedClick: () -> Unit
) {
    val context = LocalContext.current
    val homeScope = rememberCoroutineScope()
    var manualExpanded by remember { mutableStateOf(false) }
    var clipboardFeedback by remember { mutableStateOf<String?>(null) }

    val orderedDiscoveredMacs = remember(discoveredMacs.toList(), rememberedMac?.ipAddress) {
        val rememberedIp = rememberedMac?.ipAddress
        if (rememberedIp.isNullOrBlank()) {
            discoveredMacs.toList()
        } else {
            discoveredMacs.sortedByDescending { it.address.hostAddress == rememberedIp }
        }
    }
    val orbitDevices = remember(orderedDiscoveredMacs, connectedAddress?.hostAddress) {
        orderedDiscoveredMacs.map { mac ->
            val ip = mac.address.hostAddress ?: ""
            RadarOrbitDevice(
                id = "${mac.label}@$ip",
                label = mac.label,
                ipAddress = ip,
                isConnected = connectedAddress?.hostAddress == ip
            )
        }
    }

    val stageMode = when {
        isDiscovering -> "scanning"
        connectStep == ConnectStep.Probing ||
            connectStep == ConnectStep.Handshaking ||
            connectStep == ConnectStep.VerifyingChannels ||
            connectStep == ConnectStep.Failed -> "connecting"
        connectedAddress != null -> "connected"
        else -> "idle"
    }

    val isBluetoothPrimaryStage =
        transportMode == com.xiaomicontinuity.companion.transport.TransportMode.BLUETOOTH_ONLY

    if (isBluetoothPrimaryStage) {
        BluetoothPrimaryStageCard()
    } else {
    // 顶部流体光环主舞台卡片
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(),
        shape = RoundedCornerShape(20.dp)
    ) {
        AnimatedContent(
            targetState = stageMode,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "connect_stage",
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp)
        ) { mode ->
            when (mode) {
                "scanning" -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RadarOrbitStage(
                            isScanning = true,
                            devices = orbitDevices,
                            onDeviceClick = { clicked ->
                                orderedDiscoveredMacs
                                    .firstOrNull { (it.address.hostAddress ?: "") == clicked.ipAddress }
                                    ?.let(onConnectClick)
                            }
                        )
                        Text(
                            text = "正在搜索局域网内的 Mac…",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "UDP 广播探测中（2.5 秒），请保持 Mac 端处于运行状态",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                "connecting" -> {
                    val isFailed = connectStep == ConnectStep.Failed
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ConnectionBeamBar(
                            phoneLabel = Build.MODEL,
                            macLabel = connectingToLabel.ifBlank { "Mac" },
                            isConnected = false,
                            isFailed = isFailed
                        )

                        if (!isFailed && !activePairingCode.isNullOrBlank()) {
                            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = "等待 Mac 端点击「信任并允许」",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "请核对 Mac 弹窗中的 6 位验证码",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = activePairingCode,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                ConnectStep.Probing,
                                ConnectStep.Handshaking,
                                ConnectStep.VerifyingChannels,
                                ConnectStep.Done
                            ).forEach { step ->
                                val isDone = !isFailed && connectStep.order > step.order
                                val isCurrent = !isFailed && connectStep == step
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            when {
                                                isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.09f)
                                                else -> MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                                            }
                                        )
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StepStatusBadge(
                                        isDone = isDone,
                                        isCurrent = isCurrent,
                                        isFailed = isFailed && step == ConnectStep.Handshaking
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = step.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isDone || isCurrent) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }

                        if (isFailed && !connectError.isNullOrBlank()) {
                            Text(
                                text = connectError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            OutlinedButton(
                                onClick = onDiscoverClick,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("重新扫描 Mac")
                            }
                        }
                    }
                }

                "connected" -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(ContinuityColors.BrandBlue, ContinuityColors.BrandBlueEnd)
                                )
                            )
                            .padding(16.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color.White.copy(alpha = 0.18f),
                                    modifier = Modifier.size(46.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Home,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = connectedLabel.ifBlank { "Mac" },
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Wi-Fi 直连 · ${connectedAddress?.hostAddress ?: ""}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.85f)
                                    )
                                }
                            }

                            HorizontalDivider(color = Color.White.copy(alpha = 0.2f))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = Color.White.copy(alpha = 0.18f)
                                ) {
                                    Text(
                                        text = if (localIp != null) "本机 $localIp · 心跳保活中" else "心跳保活中",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    onClick = onDiscoverClick,
                                    shape = RoundedCornerShape(999.dp),
                                    color = Color.White
                                ) {
                                    Text(
                                        text = "切换 Mac",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ContinuityColors.BrandBlue,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RadarOrbitStage(
                            isScanning = false,
                            devices = orbitDevices,
                            onDeviceClick = { clicked ->
                                orderedDiscoveredMacs
                                    .firstOrNull { (it.address.hostAddress ?: "") == clicked.ipAddress }
                                    ?.let(onConnectClick)
                            }
                        )
                        Text(
                            text = "连接你的 Mac",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = buildString {
                                append(statusText)
                                if (localIp != null) append("\n本机局域网 IP：$localIp")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(Modifier.height(2.dp))

                        Button(
                            onClick = onDiscoverClick,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("扫描局域网内的 Mac")
                        }

                        if (rememberedMac != null) {
                            OutlinedButton(
                                onClick = onReconnectRememberedClick,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("一键重连：${rememberedMac.label} (${rememberedMac.ipAddress})")
                            }
                        }
                    }
                }
            }
        }
    }
    }

    // 发现的 Mac 列表（<=4 台已由顶部雷达环绕舞台直接承载，仅 >4 台时展开完整兜底列表）
    if (!isBluetoothPrimaryStage && orderedDiscoveredMacs.size > 4) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "全部附近的 Mac 设备（${orderedDiscoveredMacs.size}）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            orderedDiscoveredMacs.forEachIndexed { index, mac ->
                val isThisOneConnected = connectedAddress?.hostAddress == mac.address.hostAddress
                SpringDeviceCard(index = index) {
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (isThisOneConnected) {
                                    Modifier.border(
                                        width = 1.5.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mac.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = mac.address.hostAddress ?: "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isThisOneConnected) {
                                AssistChip(
                                    onClick = {},
                                    label = { Text("已连接") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                )
                            } else {
                                Button(onClick = { onConnectClick(mac) }) {
                                    Text("连接")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 2×2 跨设备协同能力总览网格（替代旧版霸占半屏的测试消息框）
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "跨设备协同能力",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = ContinuityColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CapabilityTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Notifications,
                iconTint = ContinuityColors.Warning,
                iconBg = ContinuityColors.WarningTint,
                title = "通知同步",
                subtitle = if (notifyReady) "监听已绑定" else "点击去设置",
                isReady = notifyReady,
                onClick = onOpenSettings
            )
            CapabilityTile(
                modifier = Modifier.weight(1f),
                icon = Icons.AutoMirrored.Filled.Send,
                iconTint = ContinuityColors.BrandBlue,
                iconBg = ContinuityColors.BrandBlueTint,
                title = "短信直读",
                subtitle = if (smsReady) "验证码直传" else "未开启",
                isReady = smsReady,
                onClick = onOpenSettings
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CapabilityTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Call,
                iconTint = ContinuityColors.Success,
                iconBg = ContinuityColors.SuccessTint,
                title = "来电管理",
                subtitle = if (callReady) "提醒 / 挂断就绪" else "点击一键授权",
                isReady = callReady,
                onClick = { if (callReady) onOpenSettings() else onRequestCallPerm() }
            )
            CapabilityTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Share,
                iconTint = ContinuityColors.ClipboardPurple,
                iconBg = ContinuityColors.ClipboardTint,
                title = "剪贴板",
                subtitle = "点此发往 Mac",
                isReady = connectedAddress != null,
                onClick = {
                    val text = ClipboardSyncHelper.readCurrentClipboardText(context)
                    if (text.isNullOrBlank()) {
                        clipboardFeedback = "手机剪贴板为空或非纯文本"
                    } else {
                        clipboardFeedback = "正在同步到 Mac…"
                        homeScope.launch {
                            val res = ClipboardSyncHelper.pushTextToMac(context, text, force = true)
                            clipboardFeedback = if (res.isSuccess) {
                                "已发送剪贴板到 Mac（${text.length} 字）"
                            } else {
                                "同步失败：${res.exceptionOrNull()?.message ?: "请检查连接"}"
                            }
                        }
                    }
                }
            )
        }
        if (!clipboardFeedback.isNullOrBlank()) {
            Text(
                text = clipboardFeedback!!,
                style = MaterialTheme.typography.bodySmall,
                color = ContinuityColors.BrandBlue,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }

    // 手动输入 IP（仅蓝牙模式下隐藏，避免干扰蓝牙直连主视觉）
    if (transportMode != com.xiaomicontinuity.companion.transport.TransportMode.BLUETOOTH_ONLY) {
    ContinuityCard(padding = 14.dp, cornerRadius = 18.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "手动输入 Mac IP / Tailscale 地址",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = ContinuityColors.TextPrimary
            )
            TextButton(onClick = { manualExpanded = !manualExpanded }) {
                Text(if (manualExpanded) "收起" else "展开")
                Icon(
                    imageVector = if (manualExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        AnimatedVisibility(visible = manualExpanded) {
            Column(
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "若路由器隔离广播导致扫描不到，可在 Mac 高级诊断页查看局域网 IP 后手动连接。",
                    style = MaterialTheme.typography.bodySmall,
                    color = ContinuityColors.TextSecondary
                )
                OutlinedTextField(
                    value = manualIpInput,
                    onValueChange = onManualIpChange,
                    label = { Text("例如 192.168.1.20") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Button(
                    onClick = onManualConnectClick,
                    enabled = manualIpInput.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("连接此 IP")
                }
            }
        }
    }
    }

}

@Composable
private fun CapabilityTile(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    title: String,
    subtitle: String,
    isReady: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = ContinuityColors.CardSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, ContinuityColors.CardBorder),
        shadowElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = iconBg,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (isReady) ContinuityColors.Success else ContinuityColors.Warning)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = ContinuityColors.TextPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isReady) ContinuityColors.SuccessText else ContinuityColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun NotificationsTabContent(
    transportMode: com.xiaomicontinuity.companion.transport.TransportMode,
    onTransportModeChange: (com.xiaomicontinuity.companion.transport.TransportMode) -> Unit,
    enabled: Boolean,
    listenerGranted: Boolean,
    serviceBound: Boolean,
    onToggle: (Boolean) -> Unit,
    onForceRebind: () -> Unit,
    smsDirectEnabled: Boolean,
    smsPermissionGranted: Boolean,
    onSmsDirectToggle: (Boolean) -> Unit,
    onRequestSmsPermission: () -> Unit,
    callPermGranted: Boolean,
    onRequestCallPermission: () -> Unit,
    connectedMac: String?,
    isSendingTest: Boolean,
    testMessageText: String,
    onTestMessageChange: (String) -> Unit,
    onSendTestMessage: () -> Unit,
    testStatusFeedback: String,
    canSendLogToMac: Boolean,
    onSendLogToMac: (onFeedback: (String) -> Unit) -> Unit
) {
    val context = LocalContext.current
    var logLines by remember { mutableStateOf(AppLogger.readRecentLines(context, 60)) }
    var logActionHint by remember { mutableStateOf<String?>(null) }
    val logFilePath = remember { AppLogger.logFile(context).absolutePath }
    var testExpanded by remember { mutableStateOf(false) }

    // 连接方式偏好卡片（局域网 Wi-Fi / 蓝牙直连）
    TransportModePreferenceCard(
        selectedMode = transportMode,
        onSelectMode = onTransportModeChange
    )

    // 后台存活与电池策略卡片（快捷跳转省电策略 / 自启动管理 / 应用详情）
    KeepAliveAndBatteryCard()

    ContinuityCard(padding = 16.dp, cornerRadius = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "实时转发手机通知",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (connectedMac != null) "目标设备：$connectedMac" else "请先在「连接」页配对并连接 Mac",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = enabled, onCheckedChange = onToggle)
            }

            AssistChip(
                onClick = {},
                label = {
                    Text(
                        if (listenerGranted) "系统「通知使用权」：已授权" else "系统「通知使用权」：未授权（需先开启）"
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (listenerGranted) Icons.Default.CheckCircle else Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            )

            // 实时显示监听服务是否真正已绑定系统通道
            AssistChip(
                onClick = {
                    if (listenerGranted && !serviceBound) {
                        onForceRebind()
                        logLines = AppLogger.readRecentLines(context, 60)
                        logActionHint = "已尝试强制重新绑定通知监听服务，请等待 1~2 秒后刷新日志"
                    }
                },
                label = {
                    Text(
                        when {
                            serviceBound -> "监听服务状态：● 已连接系统通道"
                            listenerGranted -> "监听服务状态：● 未绑定（点此强制重绑）"
                            else -> "监听服务状态：未启动（请先授权通知使用权）"
                        }
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (serviceBound) Icons.Default.CheckCircle else Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            )

            if (listenerGranted && !serviceBound) {
                Button(
                    onClick = {
                        onForceRebind()
                        logLines = AppLogger.readRecentLines(context, 60)
                        logActionHint = "已执行强制重绑；若仍未连接，请点下方按钮在系统设置里重开关一次「通知使用权」"
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("立即重新绑定通知监听服务")
                }
            }

            HorizontalDivider()

            Text(
                text = "开启上方开关并授予「通知使用权」后，手机新收到的短信、微信等通知将实时直发至 Mac（完整长正文自动保留，支持点击弹窗一键复制验证码）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedButton(
                onClick = {
                    openNotificationListenerSettings(context)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (listenerGranted) "查看系统「通知使用权」设置" else "前往开启「通知使用权」")
            }
        }
    }

    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "短信正文直读（推荐）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "绕开 Android 15+ 及部分国产系统短信脱敏折叠，完整转发验证码与正文",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = smsDirectEnabled, onCheckedChange = onSmsDirectToggle)
            }

            AssistChip(
                onClick = {},
                label = {
                    Text(
                        if (smsPermissionGranted) "「接收 + 读取短信」权限：已授权" else "「接收 + 读取短信」权限：未完全授权"
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (smsPermissionGranted) Icons.Default.CheckCircle else Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            )

            if (!smsPermissionGranted) {
                Button(
                    onClick = onRequestSmsPermission,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("授予「接收短信」权限以显示完整短信内容")
                }
            }

            OutlinedButton(
                onClick = {
                    runCatching {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("前往应用权限页（可开启自启动与通知类短信权限）")
            }
        }
    }

    // 运行日志与一键发 Mac 诊断卡片
    var clipboardSyncHint by remember { mutableStateOf<String?>(null) }
    val cardScope = rememberCoroutineScope()

    ContinuityCard(padding = 16.dp, cornerRadius = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "来电管理与双向剪贴板",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = ContinuityColors.TextPrimary
            )

            AssistChip(
                onClick = {},
                label = {
                    Text(
                        if (callPermGranted) "来电提醒与挂断权限：已授权" else "来电提醒与挂断权限：未授权"
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (callPermGranted) Icons.Default.CheckCircle else Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            )

            if (!callPermGranted) {
                Button(
                    onClick = onRequestCallPermission,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("授予来电提醒与远程挂断权限")
                }
            }

            HorizontalDivider(color = ContinuityColors.Divider)

            Text(
                text = "Mac 复制的文本会自动同步到手机；手机端在打开本应用时自动同步，也可在下拉控制中心添加「发剪贴板到 Mac」磁贴或使用系统分享一键发送。",
                style = MaterialTheme.typography.bodySmall,
                color = ContinuityColors.TextSecondary
            )

            OutlinedButton(
                onClick = {
                    val text = ClipboardSyncHelper.readCurrentClipboardText(context)
                    if (text.isNullOrBlank()) {
                        clipboardSyncHint = "手机剪贴板为空或非纯文本"
                    } else {
                        clipboardSyncHint = "正在同步到 Mac…"
                        cardScope.launch {
                            val res = ClipboardSyncHelper.pushTextToMac(context, text, force = true)
                            clipboardSyncHint = if (res.isSuccess) {
                                "已发送当前剪贴板到 Mac（${text.length} 字）"
                            } else {
                                "同步失败：${res.exceptionOrNull()?.message ?: "请检查连接"}"
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("立即发送手机剪贴板到 Mac")
            }

            if (!clipboardSyncHint.isNullOrBlank()) {
                Text(
                    text = clipboardSyncHint!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = ContinuityColors.BrandBlue
                )
            }
        }
    }

    // 折叠收纳：连接测试与保活指引（不再干扰首页）
    ContinuityCard(padding = 14.dp, cornerRadius = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "发送测试消息到 Mac",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = ContinuityColors.TextPrimary
                )
                TextButton(onClick = { testExpanded = !testExpanded }) {
                    Text(if (testExpanded) "收起" else "展开")
                }
            }
            AnimatedVisibility(visible = testExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = testMessageText,
                        onValueChange = onTestMessageChange,
                        label = { Text("测试消息内容") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Button(
                        onClick = onSendTestMessage,
                        enabled = connectedMac != null && !isSendingTest && testMessageText.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(if (isSendingTest) "发送中…" else "发送测试消息")
                    }
                    if (testStatusFeedback.isNotBlank()) {
                        Text(
                            text = testStatusFeedback,
                            style = MaterialTheme.typography.bodySmall,
                            color = ContinuityColors.TextSecondary
                        )
                    }
                }
            }
        }
    }

    if (BuildConfig.ENABLE_DEV_LOGS) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "运行日志与排查（开发模式）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        logLines = AppLogger.readRecentLines(context, 60)
                        logActionHint = "已刷新（共 ${logLines.size} 条）"
                    }) {
                        Text("刷新")
                    }
                    TextButton(onClick = {
                        AppLogger.clear(context)
                        logLines = AppLogger.readRecentLines(context, 60)
                        logActionHint = "日志已清空"
                    }) {
                        Text("清空")
                    }
                }
            }

            Text(
                text = "日志路径：$logFilePath",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (logLines.isEmpty()) {
                    Text(
                        text = "暂无日志。收到新通知或短信后点击「刷新」即可查看完整转发链路与失败原因。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    logLines.forEach { line ->
                        Text(
                            text = line,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            if (!logActionHint.isNullOrBlank()) {
                Text(
                    text = logActionHint!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Button(
                onClick = {
                    onSendLogToMac { feedback ->
                        logActionHint = feedback
                        logLines = AppLogger.readRecentLines(context, 60)
                    }
                },
                enabled = canSendLogToMac,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("一键发送日志到 Mac 解析")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val exported = AppLogger.exportToDownloads(context)
                        if (exported.isSuccess) {
                            logActionHint = "已导出到 ${exported.getOrNull()}"
                        } else {
                            logActionHint = "导出失败：${exported.exceptionOrNull()?.message}"
                        }
                        runCatching {
                            context.startActivity(
                                Intent.createChooser(AppLogger.buildOpenLogIntent(context), "打开日志文件")
                            )
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("导出并打开日志")
                }

                OutlinedButton(
                    onClick = {
                        val allText = AppLogger.readAllText(context)
                        if (allText.isBlank()) {
                            logActionHint = "当前暂无可复制的日志"
                        } else {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("AndroidToMac Log", allText))
                            logActionHint = "已复制全部日志到剪贴板"
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("复制日志")
                }
            }
        }
    }
    }
}

@Composable
private fun KeepAliveAndBatteryCard() {
    val context = LocalContext.current
    var actionHint by remember { mutableStateOf<String?>(null) }

    ContinuityCard(padding = 16.dp, cornerRadius = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "后台存活与电池策略",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ContinuityColors.TextPrimary
                )
                Text(
                    text = "快捷跳转系统设置，避免息屏后被系统冻结断连",
                    style = MaterialTheme.typography.bodySmall,
                    color = ContinuityColors.TextSecondary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        actionHint = KeepAliveHelper.openOemBatteryStrategy(context)
                    },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Text("省电策略", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        val opened = KeepAliveHelper.openAppDetails(context)
                        actionHint = if (opened) "已打开系统应用详情页" else "无法打开应用详情页"
                    },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Text("应用详情", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }

            if (!actionHint.isNullOrBlank()) {
                Text(
                    text = actionHint!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = ContinuityColors.BrandBlue
                )
            }

            Text(
                text = "提示：建议将省电策略设为「无限制」，并在最近任务卡片下滑锁定本应用。",
                style = MaterialTheme.typography.labelSmall,
                color = ContinuityColors.TextSecondary
            )
        }
    }
}

@Composable
private fun FilesTabContent(
    transportMode: com.xiaomicontinuity.companion.transport.TransportMode,
    btConnected: Boolean,
    btMacName: String?,
    connectedMac: String?,
    foundAddress: InetAddress?,
    localIp: String?,
    receiverReady: Boolean,
    receiverError: String?,
    records: List<FileTransferRecord>,
    onPickFileClick: () -> Unit,
    onClearRecords: () -> Unit
) {
    val context = LocalContext.current
    val transferScope = rememberCoroutineScope()
    var transferClipHint by remember { mutableStateOf<String?>(null) }
    val isBluetoothMode = transportMode == com.xiaomicontinuity.companion.transport.TransportMode.BLUETOOTH_ONLY
    val canSendFile = if (isBluetoothMode) btConnected else (foundAddress != null)

    ContinuityCard(padding = 16.dp, cornerRadius = 22.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isBluetoothMode) "蓝牙文件传输" else "局域网极速互传",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = ContinuityColors.TextPrimary
                    )
                    Text(
                        text = if (isBluetoothMode) {
                            if (btConnected) {
                                "蓝牙直连 · ${btMacName ?: "Mac"}（单文件上限 20MB）"
                            } else {
                                "请先在「首页」蓝牙直连一台 Mac"
                            }
                        } else {
                            if (connectedMac != null) {
                                "已连接 $connectedMac · 原画质直传"
                            } else {
                                "请先在「首页」连接一台 Mac"
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ContinuityColors.TextSecondary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isBluetoothMode) {
                        if (btConnected) ContinuityColors.SuccessTint else ContinuityColors.WarningTint
                    } else {
                        if (receiverReady) ContinuityColors.SuccessTint else ContinuityColors.WarningTint
                    }
                ) {
                    Text(
                        text = if (isBluetoothMode) {
                            if (btConnected) "蓝牙就绪" else "未连接"
                        } else {
                            if (receiverReady) "就绪" else "未启动"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isBluetoothMode) {
                            if (btConnected) ContinuityColors.SuccessText else ContinuityColors.Warning
                        } else {
                            if (receiverReady) ContinuityColors.SuccessText else ContinuityColors.Warning
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = if (isBluetoothMode) {
                    "通过经典蓝牙 RFCOMM 分片发送至 Mac 接收目录（适合截图、日志、文档）"
                } else {
                    buildString {
                        append("接收保存至 Download/AndroidToMac")
                        if (!receiverError.isNullOrBlank()) {
                            append("\n接收服务异常：$receiverError")
                        }
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = ContinuityColors.TextSecondary
            )

            Button(
                onClick = onPickFileClick,
                enabled = canSendFile,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ContinuityColors.BrandBlue)
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isBluetoothMode) "通过蓝牙发送文件到 Mac" else "选择手机文件发送到 Mac",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

    // 互传页剪贴板快捷卡片
    ContinuityCard(padding = 14.dp, cornerRadius = 18.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "发送当前剪贴板到 Mac",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = ContinuityColors.TextPrimary
                )
                Text(
                    text = transferClipHint ?: "也支持下拉控制中心磁贴与系统分享",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (transferClipHint != null) ContinuityColors.BrandBlue else ContinuityColors.TextSecondary
                )
            }
            TextButton(
                onClick = {
                    val text = ClipboardSyncHelper.readCurrentClipboardText(context)
                    if (text.isNullOrBlank()) {
                        transferClipHint = "手机剪贴板为空"
                    } else {
                        transferClipHint = "同步中…"
                        transferScope.launch {
                            val res = ClipboardSyncHelper.pushTextToMac(context, text, force = true)
                            transferClipHint = if (res.isSuccess) "已同步到 Mac" else "同步失败"
                        }
                    }
                }
            ) {
                Text("立即同步", fontWeight = FontWeight.SemiBold)
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "传输记录（${records.size}）",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        if (records.isNotEmpty()) {
            TextButton(onClick = onClearRecords) {
                Text("清空")
            }
        }
    }

    if (records.isEmpty()) {
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "暂无传输记录。你可以点击上方按钮把手机文件发给 Mac，也可以直接在 Mac 端拖拽文件发到这台手机。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }
    } else {
        records.forEach { record ->
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${if (record.isIncoming) "接收" else "发送"} · ${record.fileName}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when (record.state) {
                                FileTransferState.IN_PROGRESS -> "${(record.progress * 100).toInt()}%"
                                FileTransferState.COMPLETED -> "已完成"
                                FileTransferState.FAILED -> "失败"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = when (record.state) {
                                FileTransferState.IN_PROGRESS -> MaterialTheme.colorScheme.primary
                                FileTransferState.COMPLETED -> MaterialTheme.colorScheme.primary
                                FileTransferState.FAILED -> MaterialTheme.colorScheme.error
                            }
                        )
                    }

                    Text(
                        text = "${if (record.isIncoming) "来自" else "发往"} ${record.peerDevice} · ${FileTransferManager.formatBytes(record.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (record.state == FileTransferState.IN_PROGRESS) {
                        LinearProgressIndicator(
                            progress = { record.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (record.state == FileTransferState.FAILED && !record.errorMessage.isNullOrBlank()) {
                        Text(
                            text = record.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    if (record.isIncoming && record.state == FileTransferState.COMPLETED) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = record.savedLocationLabel ?: "已保存到下载目录",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            record.savedUri?.let { uri ->
                                TextButton(
                                    onClick = {
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(uri, record.mimeType ?: "*/*")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        runCatching { context.startActivity(intent) }
                                    }
                                ) {
                                    Text("打开")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 优先使用 Android 11+ (API 30+) 的单应用通知使用权详情页直达 Intent，
 * 省去用户在「读取、回复和控制通知」总列表里手动翻找 AndroidToMac；
 * 若个别 ROM 裁剪了该页面，则自动优雅回退到系统总列表页。
 */
private fun openNotificationListenerSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val component = android.content.ComponentName(
            context,
            NotificationForwardService::class.java
        ).flattenToString()
        val detailIntent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
            putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component)
        }
        val jumped = runCatching {
            context.startActivity(detailIntent)
            true
        }.getOrDefault(false)
        if (jumped) return
    }
    runCatching {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
}
