package com.xiaomicontinuity.companion

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xiaomicontinuity.companion.transport.BluetoothCandidateDevice
import com.xiaomicontinuity.companion.transport.BluetoothRfcommClient
import com.xiaomicontinuity.companion.transport.ClipboardSyncHelper
import com.xiaomicontinuity.companion.transport.ConnectionStore
import com.xiaomicontinuity.companion.transport.HeartbeatManager
import com.xiaomicontinuity.companion.transport.CommandReceiver
import com.xiaomicontinuity.companion.transport.TransportMode
import com.xiaomicontinuity.companion.transport.TransportRouter
import com.xiaomicontinuity.companion.ui.motion.LuminousFlowRing
import com.xiaomicontinuity.companion.ui.theme.ContinuityCard
import com.xiaomicontinuity.companion.ui.theme.ContinuityColors
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * 蓝牙模式首页顶部主舞台卡片（方案 B · 浅色冰蓝白卡 + 100→50→56→49→51.6→50 纯净高度落差回弹）：
 * - 连接中：浅色冰蓝径向光晕舞台 + 蓝青「流光圆环」（高度 236dp）
 * - 连接完成：在 1420ms 内执行 100→50→56→49→51.6→50 液面落差回弹收缩至 118dp，
 *   柔和交叉淡出圆环并浮现同色系「蓝牙已连」主卡，自然带动下方协同能力四宫格一起荡漾归位。
 * - 未连接：展示扫描与设备直连列表。
 */
@Composable
fun BluetoothPrimaryStageCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val btConnected by BluetoothRfcommClient.isConnected.collectAsState()
    val btMacName by BluetoothRfcommClient.connectedMacName.collectAsState()
    val btMacAddr by BluetoothRfcommClient.connectedMacAddress.collectAsState()
    val connectStage by BluetoothRfcommClient.connectStage.collectAsState()

    var activePairingCode by remember { mutableStateOf<String?>(null) }
    var stageFeedback by remember { mutableStateOf<String?>(null) }

    val startConnect: (BluetoothCandidateDevice) -> Unit = { dev ->
        val code = "%06d".format(Random.nextInt(100_000, 1_000_000))
        activePairingCode = code
        stageFeedback = null
        BluetoothRfcommClient.updateConnectStage(
            active = true,
            progress = 0.16f,
            label = if (dev.isBonded) "正在准备蓝牙直连…" else "发起系统蓝牙配对，请在双端点击「配对」…",
            targetName = dev.name
        )
        scope.launch {
            val res = TransportRouter.handshakeViaBluetooth(
                context = context,
                macAddress = dev.address,
                macLabel = dev.name,
                pairingCode = code
            )
            activePairingCode = null
            if (res.isSuccess) {
                val macName = res.getOrNull()?.macName ?: dev.name
                stageFeedback = "蓝牙已连接至 $macName（通知/来电/剪贴板实时同步中）"
                HeartbeatManager.start(context)
                HeartbeatManager.triggerNow()
                ClipboardSyncHelper.readCurrentClipboardText(context)?.let { clipText ->
                    ClipboardSyncHelper.pushTextToMac(context, clipText, force = false)
                }
            } else {
                stageFeedback = "蓝牙连接失败：${res.exceptionOrNull()?.message ?: "请确认 Mac 端已开启 MacToAndroid"}"
            }
        }
    }

    val showUnifiedStage = connectStage.active || btConnected
    var lastStageSnapshot by remember { mutableStateOf(connectStage) }
    if (connectStage.active) {
        lastStageSnapshot = connectStage
    }

    val expandedHeightDp = 236f
    val collapsedHeightDp = 118f
    val heightAnim = remember { Animatable(if (btConnected) collapsedHeightDp else expandedHeightDp) }
    val blendAnim = remember { Animatable(if (btConnected) 1f else 0f) }

    LaunchedEffect(btConnected, connectStage.active) {
        when {
            connectStage.active && !btConnected -> {
                blendAnim.snapTo(0f)
                heightAnim.animateTo(
                    targetValue = expandedHeightDp,
                    animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                )
            }
            btConnected -> {
                if (heightAnim.value > collapsedHeightDp + 10f) {
                    // 同步触发内容交叉淡化（前半段圆环缩隐，已连接内容浮现）
                    launch {
                        blendAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = 680, easing = FastOutSlowInEasing)
                        )
                    }
                    // 纯净 100 -> 50 -> 56 -> 49 -> 51.6 -> 50 液面高度落差回弹（1420ms，慢 0.3x 柔缓手感）
                    heightAnim.animateTo(
                        targetValue = collapsedHeightDp,
                        animationSpec = keyframes {
                            durationMillis = 1420
                            expandedHeightDp at 0 using FastOutSlowInEasing
                            collapsedHeightDp at 600 using FastOutSlowInEasing
                            (expandedHeightDp * 0.56f) at 880 using FastOutSlowInEasing
                            (expandedHeightDp * 0.49f) at 1110 using FastOutSlowInEasing
                            (expandedHeightDp * 0.516f) at 1280 using FastOutSlowInEasing
                            collapsedHeightDp at 1420
                        }
                    )
                } else {
                    blendAnim.snapTo(1f)
                    heightAnim.snapTo(collapsedHeightDp)
                }
            }
            else -> {
                blendAnim.snapTo(0f)
                heightAnim.snapTo(expandedHeightDp)
            }
        }
    }

    if (showUnifiedStage) {
        val blend = blendAnim.value
        val ringAlpha = (1f - blend * 2.1f).coerceIn(0f, 1f)
        val ringScale = 1f - blend * 0.16f
        val connAlpha = ((blend - 0.35f) / 0.45f).coerceIn(0f, 1f)
        val connShiftDp = (1f - connAlpha) * 8f

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightAnim.value.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(
                    Brush.linearGradient(
                        colors = listOf(Color(0xFFEFF6FF), Color(0xFFFFFFFF))
                    )
                )
                .border(
                    width = 1.dp,
                    color = ContinuityColors.BrandBlue.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(20.dp)
                )
        ) {
            // 1. 流光圆环层（连接中及收缩前半段可见）
            if (ringAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = ringAlpha
                            scaleX = ringScale
                            scaleY = ringScale
                        },
                    contentAlignment = Alignment.Center
                ) {
                    LuminousFlowRing(
                        progress = if (btConnected) 1.0f else lastStageSnapshot.progress.coerceAtLeast(0.15f),
                        targetName = lastStageSnapshot.targetName.ifBlank { btMacName.orEmpty() },
                        stageLabel = if (btConnected) {
                            "5/5 蓝牙握手成功"
                        } else {
                            val base = lastStageSnapshot.label.ifBlank { "正在建立蓝牙连接…" }
                            val code = activePairingCode
                            if (code != null && lastStageSnapshot.progress >= 0.72f) "$base（核对码 $code）" else base
                        },
                        showCardFrame = false
                    )
                }
            }

            // 2. 方案 B 浅色冰蓝「蓝牙已连」主卡层（收缩中段丝滑浮现）
            if (connAlpha > 0.01f) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = connAlpha
                            translationY = connShiftDp * density
                        }
                        .padding(14.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(13.dp),
                            color = ContinuityColors.BrandBlue,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = btMacName?.ifBlank { "Mac" } ?: "Mac",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = ContinuityColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "蓝牙直连 · ${btMacAddr ?: "RFCOMM"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = ContinuityColors.TextSecondary
                            )
                        }
                    }

                    HorizontalDivider(color = ContinuityColors.BrandBlue.copy(alpha = 0.10f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = ContinuityColors.SuccessTint
                        ) {
                            Text(
                                text = "● RFCOMM 长连接 · 心跳保活中",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = ContinuityColors.SuccessText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            onClick = { BluetoothRfcommClient.disconnect(context) },
                            shape = RoundedCornerShape(999.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, ContinuityColors.CardBorder)
                        ) {
                            Text(
                                text = "断开蓝牙",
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
        return
    }

    ContinuityCard(padding = 18.dp, cornerRadius = 20.dp) {
        BluetoothDevicePickerBody(
            headerTitle = "蓝牙配对与直连",
            headerSubtitle = "已优先置顶电脑设备；支持直接扫描未配对的 Mac 并一键双向配对",
            externalFeedback = stageFeedback,
            onRequestConnect = startConnect
        )
    }
}

/**
 * 首页经典蓝牙无网直连卡片（自动模式下折叠收纳）：
 */
@Composable
fun BluetoothDirectConnectCard() {
    val context = LocalContext.current
    val btConnected by BluetoothRfcommClient.isConnected.collectAsState()
    val btMacName by BluetoothRfcommClient.connectedMacName.collectAsState()
    val btMacAddr by BluetoothRfcommClient.connectedMacAddress.collectAsState()
    var expanded by remember { mutableStateOf(btConnected) }

    ContinuityCard(padding = 14.dp, cornerRadius = 18.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (btConnected) ContinuityColors.Success else ContinuityColors.BrandBlue)
                )
                Column {
                    Text(
                        text = "蓝牙无网直连（RFCOMM）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = ContinuityColors.TextPrimary
                    )
                    Text(
                        text = if (btConnected) {
                            "已连接：${btMacName ?: btMacAddr ?: "Mac"}"
                        } else {
                            "无 Wi-Fi 或公司隔离网络时可直连同步通知/来电/剪贴板"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (btConnected) ContinuityColors.Success else ContinuityColors.TextSecondary
                    )
                }
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "收起" else "展开")
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (btConnected) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "蓝牙通道活跃 · ${btMacAddr ?: ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ContinuityColors.Success,
                            fontWeight = FontWeight.Medium
                        )
                        OutlinedButton(
                            onClick = { BluetoothRfcommClient.disconnect(context) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("断开蓝牙")
                        }
                    }
                } else {
                    BluetoothDevicePickerBody(
                        headerTitle = "电脑设备（优先置顶）",
                        headerSubtitle = "支持直接扫描未配对的 Mac 并拉起双端系统配对"
                    )
                }
            }
        }
    }
}

@Composable
private fun BluetoothDevicePickerBody(
    headerTitle: String,
    headerSubtitle: String,
    externalFeedback: String? = null,
    onRequestConnect: ((BluetoothCandidateDevice) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val candidates by BluetoothRfcommClient.candidates.collectAsState()
    val isScanning by BluetoothRfcommClient.isScanning.collectAsState()
    val diagLogs by BluetoothRfcommClient.diagnosticLogs.collectAsState()

    var hasPermission by remember { mutableStateOf(BluetoothRfcommClient.hasBluetoothPermission(context)) }
    var connectingAddress by remember { mutableStateOf<String?>(null) }
    var activePairingCode by remember { mutableStateOf<String?>(null) }
    var feedback by remember(externalFeedback) { mutableStateOf(externalFeedback) }
    var othersExpanded by remember { mutableStateOf(false) }
    var diagExpanded by remember { mutableStateOf(true) }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            BluetoothRfcommClient.refreshBondedDevices(context)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            BluetoothRfcommClient.stopDiscovery(context)
        }
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasPermission = BluetoothRfcommClient.hasBluetoothPermission(context)
        if (hasPermission) {
            BluetoothRfcommClient.refreshBondedDevices(context)
            feedback = null
        } else {
            feedback = "请授予「附近设备（蓝牙）」扫描与连接权限后再操作"
        }
    }

    val computerDevices = remember(candidates) { candidates.filter { it.isComputer } }
    val otherDevices = remember(candidates) { candidates.filter { !it.isComputer } }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = ContinuityColors.TextPrimary
                )
                Text(
                    text = headerSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = ContinuityColors.TextSecondary
                )
            }
            if (hasPermission) {
                TextButton(
                    onClick = {
                        if (isScanning) {
                            BluetoothRfcommClient.stopDiscovery(context)
                        } else {
                            feedback = null
                            val res = BluetoothRfcommClient.startDiscovery(context)
                            if (res.isFailure) {
                                feedback = res.exceptionOrNull()?.message
                            }
                        }
                    }
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = ContinuityColors.BrandBlue
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("停止扫描")
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("扫描附近蓝牙")
                    }
                }
            }
        }

        if (!hasPermission) {
            Text(
                text = "需要授予「附近设备（蓝牙）」权限，才能扫描附近未配对的 Mac 并建立经典蓝牙直连。",
                style = MaterialTheme.typography.bodySmall,
                color = ContinuityColors.TextSecondary
            )
            Button(
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        btPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.BLUETOOTH_CONNECT,
                                Manifest.permission.BLUETOOTH_SCAN
                            )
                        )
                    } else {
                        hasPermission = true
                        BluetoothRfcommClient.refreshBondedDevices(context)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("授权蓝牙扫描与连接权限")
            }
        } else {
            val triggerConnect: (BluetoothCandidateDevice) -> Unit = { dev ->
                if (onRequestConnect != null) {
                    onRequestConnect(dev)
                } else {
                    val code = "%06d".format(Random.nextInt(100_000, 1_000_000))
                    connectingAddress = dev.address
                    activePairingCode = code
                    feedback = if (dev.isBonded) {
                        "正在通过蓝牙连接 ${dev.name}…"
                    } else {
                        "正在发起双端系统蓝牙配对，请在手机与 Mac 弹框中同时点击「配对」…"
                    }
                    scope.launch {
                        val res = TransportRouter.handshakeViaBluetooth(
                            context = context,
                            macAddress = dev.address,
                            macLabel = dev.name,
                            pairingCode = code
                        )
                        connectingAddress = null
                        activePairingCode = null
                        if (res.isSuccess) {
                            val macName = res.getOrNull()?.macName ?: dev.name
                            feedback = "蓝牙已连接至 $macName（通知/来电/剪贴板实时同步中）"
                            HeartbeatManager.start(context)
                            HeartbeatManager.triggerNow()
                            ClipboardSyncHelper.readCurrentClipboardText(context)?.let { clipText ->
                                ClipboardSyncHelper.pushTextToMac(context, clipText, force = false)
                            }
                        } else {
                            feedback = "蓝牙连接失败：${res.exceptionOrNull()?.message ?: "请确认 Mac 端已开启 MacToAndroid"}"
                        }
                    }
                }
            }

            if (computerDevices.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ContinuityColors.PageBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isScanning) {
                            "正在扫描附近的 Mac / 电脑设备…（若未扫到新 Mac，请在电脑打开「系统设置 → 蓝牙」保持该页面开启）"
                        } else {
                            "暂未发现电脑设备。点击右上角「扫描附近蓝牙」可发现未配对的新 Mac（需在电脑打开「系统设置 → 蓝牙」页面）。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ContinuityColors.TextSecondary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                computerDevices.forEachIndexed { idx, dev ->
                    if (idx > 0) HorizontalDivider(color = ContinuityColors.Divider)
                    BluetoothDeviceRow(
                        dev = dev,
                        isConnecting = connectingAddress == dev.address,
                        anyConnecting = connectingAddress != null,
                        onClick = { triggerConnect(dev) }
                    )
                }
            }

            Text(
                text = "提示：若未扫到未配对的新 Mac，请在电脑打开「系统设置 → 蓝牙」页面后再点击「扫描附近蓝牙」。",
                style = MaterialTheme.typography.labelSmall,
                color = ContinuityColors.TextSecondary
            )

            // 非电脑设备默认折叠收纳
            if (otherDevices.isNotEmpty()) {
                HorizontalDivider(color = ContinuityColors.Divider)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "其他蓝牙设备（${otherDevices.size} 个非电脑设备）",
                        style = MaterialTheme.typography.bodySmall,
                        color = ContinuityColors.TextSecondary
                    )
                    TextButton(onClick = { othersExpanded = !othersExpanded }) {
                        Text(if (othersExpanded) "收起" else "展开")
                        Icon(
                            imageVector = if (othersExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                AnimatedVisibility(visible = othersExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        otherDevices.forEachIndexed { idx, dev ->
                            if (idx > 0) HorizontalDivider(color = ContinuityColors.Divider)
                            BluetoothDeviceRow(
                                dev = dev,
                                isConnecting = connectingAddress == dev.address,
                                anyConnecting = connectingAddress != null,
                                onClick = { triggerConnect(dev) }
                            )
                        }
                    }
                }
            }
        }

        if (activePairingCode != null) {
            Text(
                text = "应用握手核对码：$activePairingCode（已通过 Wi-Fi 配对过的设备将免密秒连）",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = ContinuityColors.BrandBlue
            )
        }

        if (!feedback.isNullOrBlank()) {
            Text(
                text = feedback!!,
                style = MaterialTheme.typography.bodySmall,
                color = if (feedback!!.startsWith("蓝牙已连接")) ContinuityColors.Success else ContinuityColors.TextSecondary
            )
        }

        if (diagLogs.isNotEmpty()) {
            HorizontalDivider(color = ContinuityColors.Divider)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "蓝牙配对诊断日志（${diagLogs.size}）",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ContinuityColors.TextPrimary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { BluetoothRfcommClient.clearDiag() }) {
                        Text("清空")
                    }
                    TextButton(onClick = { diagExpanded = !diagExpanded }) {
                        Text(if (diagExpanded) "收起" else "展开")
                    }
                }
            }
            AnimatedVisibility(visible = diagExpanded) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ContinuityColors.PageBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        diagLogs.takeLast(12).forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.labelSmall,
                                color = ContinuityColors.TextSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BluetoothDeviceRow(
    dev: BluetoothCandidateDevice,
    isConnecting: Boolean,
    anyConnecting: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = dev.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (dev.isComputer) FontWeight.SemiBold else FontWeight.Medium,
                    color = ContinuityColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (!dev.isBonded) ContinuityColors.SuccessTint else ContinuityColors.BrandBlueTint
                ) {
                    Text(
                        text = if (!dev.isBonded) "新发现" else "已配对",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (!dev.isBonded) ContinuityColors.SuccessText else ContinuityColors.BrandBlue,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
            Text(
                text = "${dev.categoryLabel} · ${dev.address}",
                style = MaterialTheme.typography.bodySmall,
                color = ContinuityColors.TextSecondary
            )
        }
        Spacer(Modifier.width(8.dp))
        Button(
            enabled = !anyConnecting,
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (dev.isComputer) ContinuityColors.BrandBlue else ContinuityColors.TextSecondary
            )
        ) {
            if (isConnecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            } else {
                Text(if (dev.isBonded) "蓝牙直连" else "配对并连接")
            }
        }
    }
}

/**
 * 设置页连接方式偏好卡片：支持两档切换（局域网 Wi-Fi / 蓝牙直连），两通道严格隔离。
 */
@Composable
fun TransportModePreferenceCard(
    selectedMode: TransportMode,
    onSelectMode: (TransportMode) -> Unit
) {
    val context = LocalContext.current
    val store = remember { ConnectionStore(context) }

    ContinuityCard(padding = 16.dp, cornerRadius = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "连接方式偏好",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = ContinuityColors.TextPrimary
            )
            Text(
                text = selectedMode.description,
                style = MaterialTheme.typography.bodySmall,
                color = ContinuityColors.TextSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TransportMode.entries.forEach { mode ->
                    val selected = (selectedMode == mode)
                    FilterChip(
                        selected = selected,
                        onClick = {
                            onSelectMode(mode)
                            store.setTransportMode(mode)
                            if (mode == TransportMode.WIFI_ONLY) {
                                BluetoothRfcommClient.disconnect(context)
                                CommandReceiver.start(context)
                                HeartbeatManager.triggerNow()
                            } else {
                                CommandReceiver.stop()
                                // 切换到蓝牙模式时不自动拉起建连，等待用户在首页点击「蓝牙直连」
                            }
                        },
                        label = { Text(mode.displayName) },
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else null
                    )
                }
            }
        }
    }
}
