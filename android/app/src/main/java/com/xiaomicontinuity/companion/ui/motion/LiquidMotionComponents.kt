package com.xiaomicontinuity.companion.ui.motion

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * B. 流体光环（Liquid Morph）：
 * 使用纯 Compose Canvas 绘制多谐波有机形变流体光球 + 双轨环绕能量粒子。
 * - isActive = true（扫描中）：流畅形变 + 双粒子快速环绕 + 柔和脉冲光晕。
 * - isActive = false（空闲态）：轻微缓慢呼吸光环，保持高级感且低功耗。
 */
@Composable
fun LiquidOrbScanner(
    isActive: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 112.dp
) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val secondary = MaterialTheme.colorScheme.secondary

    val infinite = rememberInfiniteTransition(label = "liquid_orb")
    val phase1 by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isActive) 2800 else 5600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase1"
    )
    val phase2 by infinite.animateFloat(
        initialValue = (2f * PI).toFloat(),
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isActive) 3600 else 6800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase2"
    )
    val orbitAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isActive) 1900 else 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbit"
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    val morphStrength by animateFloatAsState(
        targetValue = if (isActive) 1f else 0.38f,
        animationSpec = tween(420),
        label = "morph_strength"
    )

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val baseRadius = this.size.minDimension * 0.30f * pulse

            // 外层柔和呼吸光晕
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primary.copy(alpha = if (isActive) 0.24f else 0.12f),
                        tertiary.copy(alpha = if (isActive) 0.10f else 0.04f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = this.size.minDimension * 0.50f
                ),
                radius = this.size.minDimension * 0.50f,
                center = Offset(cx, cy)
            )

            // 主有机流体形变路径：r(θ) = R + a1*sin(3θ + φ1) + a2*cos(2θ + φ2)
            val steps = 72
            val amp1 = baseRadius * 0.13f * morphStrength
            val amp2 = baseRadius * 0.09f * morphStrength
            val blobPath = Path()
            for (i in 0..steps) {
                val theta = (i.toFloat() / steps) * (2f * PI).toFloat()
                val r = baseRadius + amp1 * sin(3f * theta + phase1) + amp2 * cos(2f * theta + phase2)
                val x = cx + r * cos(theta)
                val y = cy + r * sin(theta)
                if (i == 0) blobPath.moveTo(x, y) else blobPath.lineTo(x, y)
            }
            blobPath.close()

            drawPath(
                path = blobPath,
                brush = Brush.radialGradient(
                    colors = listOf(
                        primary.copy(alpha = 0.42f),
                        tertiary.copy(alpha = 0.22f),
                        secondary.copy(alpha = 0.12f)
                    ),
                    center = Offset(cx - baseRadius * 0.25f, cy - baseRadius * 0.25f),
                    radius = baseRadius * 1.45f
                )
            )
            drawPath(
                path = blobPath,
                brush = Brush.linearGradient(
                    colors = listOf(
                        primary.copy(alpha = 0.85f),
                        tertiary.copy(alpha = 0.65f)
                    )
                ),
                style = Stroke(width = 2.dp.toPx())
            )

            // 双轨环绕能量光点
            val orbitRadiusX = this.size.minDimension * 0.40f
            val orbitRadiusY = this.size.minDimension * 0.29f
            val dot1 = Offset(
                cx + orbitRadiusX * cos(orbitAngle),
                cy + orbitRadiusY * sin(orbitAngle)
            )
            val dot2Angle = -orbitAngle + PI.toFloat() * 0.85f
            val dot2 = Offset(
                cx + orbitRadiusY * cos(dot2Angle),
                cy + orbitRadiusX * sin(dot2Angle)
            )

            drawCircle(
                color = primary.copy(alpha = if (isActive) 0.95f else 0.45f),
                radius = if (isActive) 4.5.dp.toPx() else 3.dp.toPx(),
                center = dot1
            )
            drawCircle(
                color = tertiary.copy(alpha = if (isActive) 0.85f else 0.35f),
                radius = if (isActive) 3.5.dp.toPx() else 2.5.dp.toPx(),
                center = dot2
            )
        }
    }
}

/**
 * 双端流体光束连接条：手机 ━━━ 流体高光 ━━━ Mac
 */
@Composable
fun ConnectionBeamBar(
    phoneLabel: String,
    macLabel: String,
    isConnected: Boolean,
    isFailed: Boolean,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val error = MaterialTheme.colorScheme.error
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val successColor = Color(0xFF1E9E5A)

    val infinite = rememberInfiniteTransition(label = "beam")
    val beamProgress by infinite.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "beam_offset"
    )

    val stateTrackColor by animateColorAsState(
        targetValue = when {
            isConnected -> successColor
            isFailed -> error.copy(alpha = 0.55f)
            else -> trackColor
        },
        animationSpec = tween(350),
        label = "track_color"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = phoneLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.32f)
        )

        Canvas(
            modifier = Modifier
                .weight(0.36f)
                .height(6.dp)
        ) {
            val h = size.height
            val w = size.width
            val r = CornerRadius(h / 2f, h / 2f)
            drawRoundRect(
                color = stateTrackColor,
                size = Size(w, h),
                cornerRadius = r
            )
            if (!isConnected && !isFailed) {
                val beamW = w * 0.46f
                val left = w * beamProgress - beamW / 2f
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            primary,
                            tertiary,
                            Color.Transparent
                        ),
                        startX = left,
                        endX = left + beamW
                    ),
                    size = Size(w, h),
                    cornerRadius = r
                )
            }
        }

        Text(
            text = macLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.32f)
        )
    }
}

/**
 * 流体双弧微旋转环（用于正在执行的单个握手步骤）
 */
@Composable
fun LiquidStepSpinner(modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val infinite = rememberInfiniteTransition(label = "step_spin")
    val rotation by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rot"
    )

    Canvas(modifier = modifier.size(18.dp)) {
        val stroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
        drawArc(
            color = primary,
            startAngle = rotation,
            sweepAngle = 125f,
            useCenter = false,
            style = stroke
        )
        drawArc(
            color = tertiary.copy(alpha = 0.7f),
            startAngle = rotation + 185f,
            sweepAngle = 95f,
            useCenter = false,
            style = stroke
        )
    }
}

/**
 * 步骤完成/失败弹性微徽章
 */
@Composable
fun StepStatusBadge(
    isDone: Boolean,
    isCurrent: Boolean,
    isFailed: Boolean
) {
    val successColor = Color(0xFF1E9E5A)
    val errorColor = MaterialTheme.colorScheme.error

    when {
        isCurrent && !isDone && !isFailed -> LiquidStepSpinner()
        isDone -> {
            val scale by animateFloatAsState(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                ),
                label = "done_pop"
            )
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(CircleShape)
                    .background(successColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = successColor,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
        isFailed -> {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(errorColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = null,
                    tint = errorColor,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
        else -> {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .border(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = CircleShape
                    )
            )
        }
    }
}

/**
 * 扫描到的设备卡片错峰弹簧入场容器
 */
@Composable
fun SpringDeviceCard(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay((index * 60L).coerceAtMost(300L))
        visible = true
    }

    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = 360f
        ),
        label = "spring_card"
    )

    Box(
        modifier = modifier.graphicsLayer {
            alpha = progress.coerceIn(0f, 1f)
            translationY = (1f - progress) * 28f
            val s = 0.96f + 0.04f * progress
            scaleX = s
            scaleY = s
        }
    ) {
        content()
    }
}

/**
 * 已连接状态主舞台内容：绿色收敛光环 + 通道就绪胶囊 + 切换设备入口
 */
@Composable
fun ConnectedHeroStage(
    macName: String,
    macIp: String,
    localIp: String?,
    onRescanClick: () -> Unit
) {
    val successColor = Color(0xFF1E9E5A)
    var popped by remember { mutableStateOf(false) }
    LaunchedEffect(macName, macIp) { popped = true }

    val badgeScale by animateFloatAsState(
        targetValue = if (popped) 1f else 0.5f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "connected_pop"
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .graphicsLayer {
                    scaleX = badgeScale
                    scaleY = badgeScale
                }
                .clip(CircleShape)
                .background(successColor.copy(alpha = 0.14f))
                .border(2.dp, successColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = successColor,
                modifier = Modifier.size(30.dp)
            )
        }

        Text(
            text = "已连接 $macName",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )

        Text(
            text = buildString {
                append(macIp)
                if (localIp != null) append(" · 本机 $localIp")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusBadgePill(label = "通知通道 ✓", color = successColor)
            StatusBadgePill(label = "文件直传 ✓", color = successColor)
        }

        Spacer(Modifier.height(2.dp))

        OutlinedButton(onClick = onRescanClick) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("重新扫描 / 切换 Mac")
        }
    }
}

@Composable
private fun StatusBadgePill(label: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.12f),
        shape = RoundedCornerShape(999.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/**
 * 雷达环绕舞台中的单个 Mac 设备数据模型。
 */
data class RadarOrbitDevice(
    val id: String,
    val label: String,
    val ipAddress: String,
    val isConnected: Boolean = false
)

/**
 * 雷达环绕主舞台：
 * - 中心为流体光球 `LiquidOrbScanner`，背景叠加极淡同心轨道虚线；
 * - 发现的 Mac 设备按左上 -> 右上 -> 左下 -> 右下 4 象限环绕分布（最多展示 4 台，超量由下方列表兜底）；
 * - 点击任意设备节点直接发起连接。
 */
@Composable
fun RadarOrbitStage(
    isScanning: Boolean,
    devices: List<RadarOrbitDevice>,
    onDeviceClick: (RadarOrbitDevice) -> Unit,
    modifier: Modifier = Modifier
) {
    val visibleDevices = remember(devices) { devices.take(4) }
    val stageHeight by animateDpAsState(
        targetValue = if (visibleDevices.isEmpty()) 124.dp else 214.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "radar_stage_height"
    )

    val primary = MaterialTheme.colorScheme.primary
    val slotAlignments = remember {
        listOf(
            Alignment.TopStart,
            Alignment.TopEnd,
            Alignment.BottomStart,
            Alignment.BottomEnd
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(stageHeight),
        contentAlignment = Alignment.Center
    ) {
        // 同心轨道虚线背景
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val innerRadius = (size.minDimension * 0.34f).coerceAtLeast(48.dp.toPx())
            val outerRadius = (size.minDimension * 0.48f).coerceAtLeast(68.dp.toPx())
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 10f), 0f)

            drawCircle(
                color = primary.copy(alpha = if (isScanning) 0.16f else 0.09f),
                radius = innerRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx(), pathEffect = dashEffect)
            )
            if (visibleDevices.isNotEmpty() || isScanning) {
                drawCircle(
                    color = primary.copy(alpha = if (isScanning) 0.11f else 0.06f),
                    radius = outerRadius,
                    center = center,
                    style = Stroke(width = 1.dp.toPx(), pathEffect = dashEffect)
                )
            }
        }

        // 中心流体光球
        LiquidOrbScanner(
            isActive = isScanning,
            size = if (isScanning) 104.dp else 92.dp
        )

        // 周边环绕 Mac 设备节点（第 1 槽位固定在左上角）
        visibleDevices.forEachIndexed { index, device ->
            val alignment = slotAlignments[index]
            OrbitMacNode(
                device = device,
                index = index,
                onClick = { onDeviceClick(device) },
                modifier = Modifier
                    .align(alignment)
                    .padding(horizontal = 2.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun OrbitMacNode(
    device: RadarOrbitDevice,
    index: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val connectedGreen = Color(0xFF1E9E5A)

    var visible by remember(device.id) { mutableStateOf(false) }
    LaunchedEffect(device.id) {
        delay(index * 75L)
        visible = true
    }

    val enterScale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.35f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "orbit_node_scale"
    )
    val enterAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(260),
        label = "orbit_node_alpha"
    )

    // 柔和的悬浮呼吸微动效
    val infinite = rememberInfiniteTransition(label = "orbit_node_float")
    val floatOffset by infinite.animateFloat(
        initialValue = -2.5f,
        targetValue = 2.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 2200 + index * 280,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "float_y"
    )

    val ipTail = remember(device.ipAddress) {
        val parts = device.ipAddress.split(".")
        if (parts.size == 4) ".${parts[2]}.${parts[3]}" else device.ipAddress
    }

    Column(
        modifier = modifier
            .width(86.dp)
            .graphicsLayer {
                scaleX = enterScale
                scaleY = enterScale
                alpha = enterAlpha
                translationY = floatOffset
            }
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier
                    .size(48.dp)
                    .border(
                        width = if (device.isConnected) 2.dp else 1.2.dp,
                        color = if (device.isConnected) connectedGreen else primary.copy(alpha = 0.32f),
                        shape = CircleShape
                    ),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 4.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    MacBookVectorGlyph(
                        tint = if (device.isConnected) connectedGreen else primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            // 右上角在线 / 已连接状态点
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(if (device.isConnected) connectedGreen else primary)
            )
        }

        Text(
            text = device.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )

        if (ipTail.isNotBlank()) {
            Text(
                text = ipTail,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * 纯 Compose Canvas 绘制极简 MacBook 图标（不依赖额外图标库）。
 */
@Composable
private fun MacBookVectorGlyph(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 1.8.dp.toPx()

        // 屏幕外框
        val screenLeft = w * 0.14f
        val screenTop = h * 0.16f
        val screenW = w * 0.72f
        val screenH = h * 0.52f
        drawRoundRect(
            color = tint,
            topLeft = Offset(screenLeft, screenTop),
            size = Size(screenW, screenH),
            cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
            style = Stroke(width = stroke)
        )

        // 机身底座横线
        val baseY = h * 0.78f
        drawLine(
            color = tint,
            start = Offset(w * 0.06f, baseY),
            end = Offset(w * 0.94f, baseY),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}
