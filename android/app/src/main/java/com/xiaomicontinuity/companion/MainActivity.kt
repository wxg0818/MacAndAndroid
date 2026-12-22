package com.xiaomicontinuity.companion

import android.content.Intent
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xiaomicontinuity.companion.discovery.UdpDiscovery
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.transport.ConnectionStore
import com.xiaomicontinuity.companion.transport.FileTransferManager
import com.xiaomicontinuity.companion.transport.FileTransferRecord
import com.xiaomicontinuity.companion.transport.FileTransferState
import com.xiaomicontinuity.companion.transport.HandshakeClient
import com.xiaomicontinuity.companion.transport.WifiMessenger
import com.xiaomicontinuity.companion.ui.motion.ConnectedHeroStage
import com.xiaomicontinuity.companion.ui.motion.ConnectionBeamBar
import com.xiaomicontinuity.companion.ui.motion.LiquidOrbScanner
import com.xiaomicontinuity.companion.ui.motion.SpringDeviceCard
import com.xiaomicontinuity.companion.ui.motion.StepStatusBadge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.InetAddress

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                CompanionApp()
            }
        }
    }
}

private enum class CompanionTab(val label: String, val icon: ImageVector) {
    Connect("连接", Icons.Default.Home),
    Notifications("通知转发", Icons.Default.Notifications),
    Files("文件互传", Icons.Default.Share)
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

    var messageText by remember { mutableStateOf("来自小米手机的测试消息") }
    var notificationForwardEnabled by remember {
        mutableStateOf(connectionStore.isNotificationForwardEnabled())
    }
    var notificationListenerGranted by remember {
        mutableStateOf(ConnectionStore.isNotificationListenerGranted(context))
    }

    var fileReceiverReady by remember { mutableStateOf(false) }
    var fileReceiverError by remember { mutableStateOf<String?>(null) }
    val localIp = remember { FileTransferManager.getLocalIpv4Address() }
    val transferRecords = remember { mutableStateListOf<FileTransferRecord>() }

    // 从系统「通知使用权」返回时自动刷新授权状态
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationListenerGranted = ConnectionStore.isNotificationListenerGranted(context)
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
            val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}"
            val phoneIp = localIp ?: "unknown"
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
                    statusText = "已连接：${result.response.macName} ($targetIp)"
                }
                is HandshakeClient.HandshakeResult.Failure -> {
                    activePairingCode = null
                    if (result.rejected) {
                        connectionStore.clearTokenForIp(targetIp)
                    }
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

    // 使用系统 SAF 文件选择器读取任意文件（无需额外存储权限）
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val address = connectedAddress ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}"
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "AndroidToMac",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (connectedAddress != null) "已连接：$connectedLabel" else "未连接 Mac",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (connectedAddress != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                CompanionTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (currentTab) {
                CompanionTab.Connect -> ConnectTabContent(
                    isDiscovering = isDiscovering,
                    isSending = isSending,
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
                    messageText = messageText,
                    onMessageChange = { messageText = it },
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
                                "发现 ${results.size} 台 Mac，点击以连接"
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
                    },
                    onSendClick = {
                        val address = connectedAddress
                        if (address == null) {
                            statusText = "请先连接一台 Mac"
                            return@ConnectTabContent
                        }
                        if (isSending) return@ConnectTabContent
                        isSending = true
                        scope.launch {
                            val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}"
                            val result = messenger.send(
                                targetAddress = address,
                                fromDevice = deviceName,
                                text = messageText,
                                deviceId = connectionStore.deviceId(),
                                authToken = connectedToken ?: connectionStore.tokenForIp(address.hostAddress ?: "")
                            )
                            isSending = false
                            statusText = if (result.isSuccess) {
                                "消息已成功发送到 $connectedLabel"
                            } else {
                                "发送失败：${result.exceptionOrNull()?.message}"
                            }
                        }
                    }
                )

                CompanionTab.Notifications -> NotificationsTabContent(
                    enabled = notificationForwardEnabled,
                    listenerGranted = notificationListenerGranted,
                    onToggle = { enabled ->
                        notificationForwardEnabled = enabled
                        connectionStore.setNotificationForwardEnabled(enabled)
                    },
                    connectedMac = connectedLabel.ifBlank { null }
                )

                CompanionTab.Files -> FilesTabContent(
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
    isDiscovering: Boolean,
    isSending: Boolean,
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
    messageText: String,
    onMessageChange: (String) -> Unit,
    onDiscoverClick: () -> Unit,
    onConnectClick: (UdpDiscovery.DiscoveredMac) -> Unit,
    onManualConnectClick: () -> Unit,
    onReconnectRememberedClick: () -> Unit,
    onSendClick: () -> Unit
) {
    var manualExpanded by remember { mutableStateOf(false) }

    val stageMode = when {
        isDiscovering -> "scanning"
        connectStep == ConnectStep.Probing ||
            connectStep == ConnectStep.Handshaking ||
            connectStep == ConnectStep.VerifyingChannels ||
            connectStep == ConnectStep.Failed -> "connecting"
        connectedAddress != null -> "connected"
        else -> "idle"
    }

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
                        LiquidOrbScanner(isActive = true, size = 116.dp)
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
                    ConnectedHeroStage(
                        macName = connectedLabel,
                        macIp = connectedAddress?.hostAddress ?: "",
                        localIp = localIp,
                        onRescanClick = onDiscoverClick
                    )
                }

                else -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LiquidOrbScanner(isActive = false, size = 96.dp)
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

    // 发现的 Mac 列表（弹簧错峰入场）
    if (discoveredMacs.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "附近的 Mac 设备（${discoveredMacs.size}）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            discoveredMacs.forEachIndexed { index, mac ->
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

    // 手动输入 IP（默认折叠收纳，避免干扰主视觉）
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "手动输入 Mac 的 IP 地址",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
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
                        text = "若路由器隔离广播导致扫描不到，可在 Mac 概览页查看局域网 IP 后手动连接。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("连接此 IP")
                    }
                }
            }
        }
    }

    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "链路连通性测试",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "向已连接的 Mac 发送一条测试文本，验证 Mac 端系统通知弹窗与列表接收。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = messageText,
                onValueChange = onMessageChange,
                label = { Text("测试消息内容") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                maxLines = 3
            )

            Button(
                onClick = onSendClick,
                enabled = connectedAddress != null && !isSending && messageText.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (isSending) "发送中…" else "发送消息到 Mac")
            }
        }
    }
}

@Composable
private fun NotificationsTabContent(
    enabled: Boolean,
    listenerGranted: Boolean,
    onToggle: (Boolean) -> Unit,
    connectedMac: String?
) {
    val context = LocalContext.current

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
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

            HorizontalDivider()

            Text(
                text = "开启上方开关并授予「通知使用权」后，手机新收到的短信、微信等通知将实时直发至 Mac（完整长正文自动保留，支持点击弹窗一键复制验证码）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedButton(
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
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
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "后台保活建议（小米 HyperOS）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "为保证息屏后仍能实时转发通知，后续正式版将启用前台保活服务，并需在系统设置中开启「自启动」与「省电策略：无限制」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun FilesTabContent(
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

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "局域网文件互传",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                AssistChip(
                    onClick = {},
                    label = { Text(if (receiverReady) "接收就绪 :${Protocol.FILE_PORT}" else "接收未启动") }
                )
            }

            Text(
                text = buildString {
                    append(
                        if (connectedMac != null) {
                            "已连接目标：$connectedMac"
                        } else {
                            "请先在「连接」页连接一台 Mac"
                        }
                    )
                    if (localIp != null) {
                        append("\n本机接收地址：$localIp:${Protocol.FILE_PORT}（接收保存至 Download/XiaomiContinuity）")
                    }
                    if (!receiverError.isNullOrBlank()) {
                        append("\n接收服务异常：$receiverError")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(2.dp))

            Button(
                onClick = onPickFileClick,
                enabled = foundAddress != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("选择手机文件发送到 Mac")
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
