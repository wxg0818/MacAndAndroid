package com.xiaomicontinuity.companion.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.xiaomicontinuity.companion.protocol.Protocol
import com.xiaomicontinuity.companion.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

data class BluetoothCandidateDevice(
    val address: String,
    val name: String,
    val isBonded: Boolean,
    val isComputer: Boolean,
    val categoryLabel: String
)

data class BluetoothConnectStage(
    val active: Boolean = false,
    val progress: Float = 0f,
    val label: String = "",
    val targetName: String = ""
)

/**
 * Android 端经典蓝牙 RFCOMM（SPP）长连接客户端：
 * - 支持读取已配对设备 + 主动扫描附近未配对设备（ACTION_FOUND）
 * - 基于 BluetoothClass（CoD）+ 名称关键词自动识别电脑/Mac 并优先排序
 * - 支持未配对设备一键拉起系统配对（createBond）并在配对完成后自动建连
 * - 支持全双工帧收发、按 reqId 匹配回包（握手/心跳）与下行指令分发（剪贴板/来电挂断）
 */
object BluetoothRfcommClient {

    /** socket.connect() 的并发关闭超时保护（毫秒），超时后直接并发 close() 打断阻塞调用。 */
    private const val SOCKET_CONNECT_TIMEOUT_MS = 6_000L
    private const val FALLBACK_CONNECT_TIMEOUT_MS = 6_000L
    private const val INSECURE_CONNECT_TIMEOUT_MS = 5_000L
    const val MAX_BT_FILE_BYTES = 20L * 1024 * 1024
    private const val BT_FILE_CHUNK_BYTES = 64 * 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectMutex = Mutex()
    private val fileSendMutex = Mutex()
    private val sessionGen = AtomicLong(0L)
    private val writeLock = Any()
    private val pendingReplies = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val pendingFileAcks = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val discoveredMap = ConcurrentHashMap<String, BluetoothCandidateDevice>()

    fun isConnecting(): Boolean = connectMutex.isLocked

    fun isManualDisconnected(): Boolean = manualDisconnected

    fun currentSessionId(): Long = sessionGen.get()

    /**
     * 全局串行化蓝牙配对/建连/握手流程，避免后台自动重连、心跳与用户手动点击同时触发
     * 并发 socket.connect() 导致 Android 蓝牙栈冲突报错（read ret: -1）。
     */
    suspend fun <T> withConnectLock(
        cancelReconnect: Boolean = false,
        block: suspend () -> T
    ): T {
        if (cancelReconnect) {
            manualDisconnected = false
            connectCancelRequested = false
            reconnectJob?.cancel()
            reconnectJob = null
        }
        return connectMutex.withLock {
            val currentJob = coroutineContext[Job]
            activeConnectJob = currentJob
            try {
                block()
            } finally {
                if (activeConnectJob === currentJob) {
                    activeConnectJob = null
                }
            }
        }
    }

    @Volatile
    private var activeSocket: BluetoothSocket? = null
    @Volatile
    private var pendingConnectSocket: BluetoothSocket? = null
    @Volatile
    private var activeConnectJob: Job? = null
    @Volatile
    private var connectCancelRequested: Boolean = false
    @Volatile
    private var activeOutput: OutputStream? = null
    @Volatile
    private var readJob: Job? = null
    @Volatile
    private var reconnectJob: Job? = null
    @Volatile
    private var manualDisconnected: Boolean = false
    @Volatile
    private var discoveryReceiver: BroadcastReceiver? = null
    @Volatile
    private var discoveryAppCtx: Context? = null

    /**
     * 物理 RFCOMM Socket 已建立，但业务层握手尚未确认。
     * 这个阶段 isConnected 必须保持 false，避免 UI 假显示“已连接”。
     */
    @Volatile
    private var socketReadyButUnconfirmed: Boolean = false

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _connectedMacName = MutableStateFlow<String?>(null)
    val connectedMacName: StateFlow<String?> = _connectedMacName.asStateFlow()

    private val _connectedMacAddress = MutableStateFlow<String?>(null)
    val connectedMacAddress: StateFlow<String?> = _connectedMacAddress.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _candidates = MutableStateFlow<List<BluetoothCandidateDevice>>(emptyList())
    val candidates: StateFlow<List<BluetoothCandidateDevice>> = _candidates.asStateFlow()

    private val _diagnosticLogs = MutableStateFlow<List<String>>(emptyList())
    val diagnosticLogs: StateFlow<List<String>> = _diagnosticLogs.asStateFlow()

    private val _connectStage = MutableStateFlow(BluetoothConnectStage())
    val connectStage: StateFlow<BluetoothConnectStage> = _connectStage.asStateFlow()

    private val _lastConnectFeedback = MutableStateFlow<String?>(null)
    val lastConnectFeedback: StateFlow<String?> = _lastConnectFeedback.asStateFlow()

    private val _activePairingCode = MutableStateFlow<String?>(null)
    val activePairingCode: StateFlow<String?> = _activePairingCode.asStateFlow()

    /**
     * 在全局常驻协程（非 Compose UI Scope）中启动用户蓝牙直连，避免界面重组、列表切换或锁屏
     * 导致 rememberCoroutineScope 被自动 cancel 而中途打断 socket.connect()。
     */
    fun startUserConnect(
        context: Context,
        dev: BluetoothCandidateDevice,
        pairingCode: String
    ) {
        val appCtx = context.applicationContext
        _activePairingCode.value = pairingCode
        _lastConnectFeedback.value = null
        updateConnectStage(
            active = true,
            progress = 0.16f,
            label = if (dev.isBonded) "正在准备蓝牙直连…" else "发起系统蓝牙配对，请在双端点击「配对」…",
            targetName = dev.name
        )
        scope.launch {
            val res = TransportRouter.handshakeViaBluetooth(
                context = appCtx,
                macAddress = dev.address,
                macLabel = dev.name,
                pairingCode = pairingCode
            )
            _activePairingCode.value = null
            if (res.isSuccess) {
                val macName = res.getOrNull()?.macName ?: dev.name
                _lastConnectFeedback.value = "蓝牙已连接至 $macName（通知/来电/剪贴板实时同步中）"
                HeartbeatManager.start(appCtx)
                HeartbeatManager.triggerNow()
                ClipboardSyncHelper.readCurrentClipboardText(appCtx)?.let { clipText ->
                    ClipboardSyncHelper.pushTextToMac(appCtx, clipText, force = false)
                }
            } else {
                val err = res.exceptionOrNull()
                _lastConnectFeedback.value = if (err is CancellationException) {
                    "已取消蓝牙连接"
                } else {
                    "蓝牙连接失败：${err?.message ?: "请确认 Mac 端已开启 MacToAndroid"}"
                }
            }
        }
    }

    fun updateConnectStage(active: Boolean, progress: Float = 0f, label: String = "", targetName: String = "") {
        _connectStage.value = BluetoothConnectStage(
            active = active,
            progress = progress.coerceIn(0f, 1f),
            label = label,
            targetName = targetName
        )
    }

    fun resetConnectStage() {
        _connectStage.value = BluetoothConnectStage()
    }

    private val diagLock = Any()
    private val diagTimeFormat = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)

    fun appendDiag(context: Context, msg: String) {
        val ts = synchronized(diagLock) { diagTimeFormat.format(java.util.Date()) }
        val line = "[$ts] $msg"
        synchronized(diagLock) {
            val next = (_diagnosticLogs.value + line).takeLast(40)
            _diagnosticLogs.value = next
        }
        AppLogger.log(context, "BtDiag", msg)
    }

    fun clearDiag() {
        synchronized(diagLock) {
            _diagnosticLogs.value = emptyList()
        }
    }

    fun hasBluetoothPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_SCAN
                ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshBondedDevices(context: Context): List<BluetoothCandidateDevice> {
        val appCtx = context.applicationContext
        if (!hasBluetoothPermission(appCtx)) {
            _candidates.value = emptyList()
            return emptyList()
        }
        val manager = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            _candidates.value = emptyList()
            return emptyList()
        }

        runCatching {
            val bonded = adapter.bondedDevices.orEmpty()
            val bondedAddrs = bonded.map { it.address }.toSet()
            // 更新已配对状态
            for ((addr, existing) in discoveredMap) {
                if (existing.isBonded && addr !in bondedAddrs) {
                    discoveredMap[addr] = existing.copy(isBonded = false)
                }
            }
            for (dev in bonded) {
                val item = toCandidate(dev, isBonded = true)
                discoveredMap[item.address] = item
            }
        }

        val sorted = buildSortedCandidates(appCtx)
        _candidates.value = sorted
        return sorted
    }

    @SuppressLint("MissingPermission")
    fun startDiscovery(context: Context): Result<Unit> {
        val appCtx = context.applicationContext
        return runCatching {
            if (!hasBluetoothPermission(appCtx)) {
                error("请先授予「附近设备（蓝牙）」扫描与连接权限")
            }
            val manager = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                ?: error("设备不支持蓝牙服务")
            val adapter = manager.adapter ?: error("未检测到蓝牙适配器")
            if (!adapter.isEnabled) {
                error("请先开启手机蓝牙")
            }

            refreshBondedDevices(appCtx)
            stopDiscovery(appCtx)

            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    when (intent?.action) {
                        BluetoothDevice.ACTION_FOUND -> {
                            val dev = extractBluetoothDevice(intent) ?: return
                            val name = runCatching { dev.name?.trim() }.getOrNull()
                            if (name.isNullOrBlank()) return
                            val bonded = runCatching { dev.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
                            val candidate = toCandidate(dev, isBonded = bonded)
                            discoveredMap[candidate.address] = candidate
                            _candidates.value = buildSortedCandidates(appCtx)
                        }
                        BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                            _isScanning.value = false
                            unregisterDiscoveryReceiver()
                        }
                    }
                }
            }

            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            ContextCompat.registerReceiver(appCtx, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            discoveryReceiver = receiver
            discoveryAppCtx = appCtx

            runCatching { adapter.cancelDiscovery() }
            val started = adapter.startDiscovery()
            if (!started) {
                unregisterDiscoveryReceiver()
                error("启动蓝牙扫描失败，请确认系统蓝牙已开启")
            }
            _isScanning.value = true
            AppLogger.log(appCtx, "BtClient", "开始主动扫描附近蓝牙设备…")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopDiscovery(context: Context) {
        val appCtx = context.applicationContext
        runCatching {
            if (hasBluetoothPermission(appCtx)) {
                val manager = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                manager?.adapter?.cancelDiscovery()
            }
        }
        _isScanning.value = false
        unregisterDiscoveryReceiver()
    }

    private fun unregisterDiscoveryReceiver() {
        val receiver = discoveryReceiver
        val ctx = discoveryAppCtx
        discoveryReceiver = null
        discoveryAppCtx = null
        if (receiver != null && ctx != null) {
            runCatching { ctx.unregisterReceiver(receiver) }
        }
    }

    /**
     * 若目标蓝牙设备尚未完成系统配对，则自动拉起系统原生配对框（双向确认）并等待完成。
     */
    @SuppressLint("MissingPermission")
    suspend fun ensureBonded(
        context: Context,
        macAddress: String,
        timeoutMs: Long = 35_000L
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        runCatching {
            if (!hasBluetoothPermission(appCtx)) {
                error("尚未授予「附近设备（蓝牙）」权限")
            }
            val manager = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                ?: error("设备不支持蓝牙服务")
            val adapter = manager.adapter ?: error("未检测到蓝牙适配器")
            if (!adapter.isEnabled) {
                error("请先开启手机蓝牙")
            }

            stopDiscovery(appCtx)
            val device = adapter.getRemoteDevice(macAddress)
            appendDiag(appCtx, "1/5 检查系统配对 addr=$macAddress bondState=${device.bondState}")
            if (device.bondState == BluetoothDevice.BOND_BONDED) {
                appendDiag(appCtx, "1/5 已完成系统蓝牙配对，跳过 createBond")
                return@runCatching
            }

            val bondDeferred = CompletableDeferred<Boolean>()
            val bondReceiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent?.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
                    val changedDev = extractBluetoothDevice(intent) ?: return
                    if (!changedDev.address.equals(macAddress, ignoreCase = true)) return
                    val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    appendDiag(appCtx, "1/5 收到配对状态变更 bondState=$state")
                    when (state) {
                        BluetoothDevice.BOND_BONDED -> bondDeferred.complete(true)
                        BluetoothDevice.BOND_NONE -> bondDeferred.complete(false)
                    }
                }
            }

            val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            ContextCompat.registerReceiver(appCtx, bondReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            try {
                if (device.bondState != BluetoothDevice.BOND_BONDING) {
                    val initiated = device.createBond()
                    appendDiag(appCtx, "1/5 调用 createBond() -> $initiated，等待双端确认…")
                    if (!initiated) {
                        error("无法发起系统蓝牙配对，请检查电脑是否开启蓝牙可发现状态")
                    }
                } else {
                    appendDiag(appCtx, "1/5 系统正在配对中(BOND_BONDING)，等待完成…")
                }
                val startMs = System.currentTimeMillis()
                val bonded = withTimeoutOrNull(timeoutMs) { bondDeferred.await() }
                val costMs = System.currentTimeMillis() - startMs
                when (bonded) {
                    true -> {
                        appendDiag(appCtx, "1/5 系统配对成功（耗时 ${costMs}ms）")
                        refreshBondedDevices(appCtx)
                        // 配对完成后给系统蓝牙栈 400ms 稳定 SDP 记录
                        delay(400L)
                    }
                    false -> {
                        appendDiag(appCtx, "1/5 系统配对被取消/拒绝（耗时 ${costMs}ms）")
                        error("系统蓝牙配对已取消或被拒绝")
                    }
                    null -> {
                        appendDiag(appCtx, "1/5 等待系统配对超时（${costMs}ms）")
                        error("等待双端系统蓝牙配对确认超时，请重试")
                    }
                }
            } finally {
                runCatching { appCtx.unregisterReceiver(bondReceiver) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun toCandidate(device: BluetoothDevice, isBonded: Boolean): BluetoothCandidateDevice {
        val rawName = runCatching { device.name?.trim() }.getOrNull()
        val name = rawName?.takeIf { it.isNotBlank() } ?: device.address
        val majorClass = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
        val lower = name.lowercase()
        val looksLikeMacName = lower.contains("macbook") ||
            lower.contains("imac") ||
            lower.contains("mac mini") ||
            lower.contains("mac studio") ||
            lower.contains("mac pro") ||
            lower.endsWith(" mac")

        val isComputer = (majorClass == BluetoothClass.Device.Major.COMPUTER) || looksLikeMacName
        val categoryLabel = when {
            isComputer -> "电脑"
            majorClass == BluetoothClass.Device.Major.PHONE -> "手机/平板"
            majorClass == BluetoothClass.Device.Major.AUDIO_VIDEO -> "音频/车载"
            majorClass == BluetoothClass.Device.Major.WEARABLE -> "穿戴设备"
            majorClass == BluetoothClass.Device.Major.PERIPHERAL -> "外设"
            else -> "其他设备"
        }
        return BluetoothCandidateDevice(
            address = device.address,
            name = name,
            isBonded = isBonded,
            isComputer = isComputer,
            categoryLabel = categoryLabel
        )
    }

    private fun buildSortedCandidates(context: Context): List<BluetoothCandidateDevice> {
        val rememberedAddr = ConnectionStore(context).lastBluetoothMac()?.address
        return discoveredMap.values.sortedWith(
            compareByDescending<BluetoothCandidateDevice> {
                rememberedAddr != null && it.address.equals(rememberedAddr, ignoreCase = true)
            }
                .thenByDescending { it.isComputer }
                .thenByDescending { !it.isBonded } // 电脑中刚扫到的新设备紧跟已记忆设备，方便首次配对
                .thenBy { it.name.lowercase() }
        )
    }

    @Suppress("DEPRECATION")
    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun connect(
        context: Context,
        macAddress: String,
        macLabel: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        runCatching {
            if (!hasBluetoothPermission(appCtx)) {
                error("尚未授予「附近设备（蓝牙）」权限，请先授权")
            }
            val manager = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                ?: error("设备不支持蓝牙服务")
            val adapter = manager.adapter ?: error("未检测到蓝牙适配器")
            if (!adapter.isEnabled) {
                error("请先开启手机蓝牙")
            }

            if (_isConnected.value && _connectedMacAddress.value == macAddress && activeSocket?.isConnected == true) {
                return@runCatching
            }

            reconnectJob?.cancel()
            stopDiscovery(appCtx)
            closeCurrentSocket(appCtx, notifyDisconnect = false)

            val device = adapter.getRemoteDevice(macAddress)
            val uuid = UUID.fromString(Protocol.BLUETOOTH_SERVICE_UUID)
            updateConnectStage(active = true, progress = 0.40f, label = "正在建立蓝牙 RFCOMM 通道（SDP）…", targetName = macLabel)

            val (socket, connectCostMs, strategyLabel) = connectWithFallback(
                appCtx = appCtx,
                device = device,
                uuid = uuid,
                macAddress = macAddress,
                macLabel = macLabel
            )

            appendDiag(appCtx, "3/5 socket.connect() 成功 [$strategyLabel]（耗时 ${connectCostMs}ms），启动读循环…")
            updateConnectStage(active = true, progress = 0.72f, label = "物理通道已就绪，发起业务握手…", targetName = macLabel)

            sessionGen.incrementAndGet()
            activeSocket = socket
            activeOutput = socket.outputStream
            // 注意：此处仅代表物理 RFCOMM 通道已打开，业务层握手尚未确认，
            // 不能在这里把 _isConnected 置为 true，否则 UI 会在握手完成前就假显示“已连接”。
            socketReadyButUnconfirmed = true
            _connectedMacAddress.value = macAddress
            _connectedMacName.value = macLabel
            AppLogger.log(appCtx, "BtClient", "经典蓝牙物理通道已建立 [$strategyLabel]（等待业务握手确认）：$macLabel ($macAddress)")

            startReadLoop(appCtx, socket, macAddress, macLabel)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectWithFallback(
        appCtx: Context,
        device: BluetoothDevice,
        uuid: UUID,
        macAddress: String,
        macLabel: String
    ): Triple<BluetoothSocket, Long, String> {
        // 策略 1：标准加密 SDP 查询建连
        val attempt1 = tryConnectOnce(
            appCtx = appCtx,
            label = "Secure-SDP",
            macAddress = macAddress,
            macLabel = macLabel,
            timeoutMs = SOCKET_CONNECT_TIMEOUT_MS
        ) { device.createRfcommSocketToServiceRecord(uuid) }
        if (attempt1.isSuccess) return attempt1.getOrThrow()

        val firstErr = attempt1.exceptionOrNull()
        if (firstErr is CancellationException || connectCancelRequested) {
            throw firstErr ?: CancellationException("已取消蓝牙连接")
        }
        val firstMsg = firstErr?.message.orEmpty()
        val isSdpOrClosedError = firstMsg.contains("read failed", ignoreCase = true) ||
            firstMsg.contains("closed", ignoreCase = true) ||
            firstMsg.contains("timeout", ignoreCase = true) ||
            firstMsg.contains("超时") ||
            firstMsg.contains("refused", ignoreCase = true) ||
            firstMsg.contains("discovery", ignoreCase = true)

        if (isSdpOrClosedError) {
            // 策略 2：Mac 重启或轮换通道后 Android 常缓存旧 SDP 记录，主动触发 fetchUuidsWithSdp() 并等待 ACTION_UUID 广播完成刷新
            updateConnectStage(active = true, progress = 0.50f, label = "正在刷新 Mac 蓝牙服务端口并重试…", targetName = macLabel)
            appendDiag(appCtx, "2/5 首次建连失败，触发 fetchUuidsWithSdp() 并等待 ACTION_UUID 刷新最新通道…")
            awaitSdpRefresh(appCtx, device, uuid, timeoutMs = 3_500L)

            val attempt2 = tryConnectOnce(
                appCtx = appCtx,
                label = "Secure-SDP-Retry",
                macAddress = macAddress,
                macLabel = macLabel,
                timeoutMs = FALLBACK_CONNECT_TIMEOUT_MS
            ) { device.createRfcommSocketToServiceRecord(uuid) }
            if (attempt2.isSuccess) return attempt2.getOrThrow()
            if (attempt2.exceptionOrNull() is CancellationException || connectCancelRequested) {
                throw attempt2.exceptionOrNull() ?: CancellationException("已取消蓝牙连接")
            }

            // 策略 3：Insecure RFCOMM（规避部分机型加密协商异常；仍通过 SDP 动态解析通道，避免盲连固定通道污染 macOS bluetoothd）
            updateConnectStage(active = true, progress = 0.60f, label = "正在尝试兼容蓝牙通道…", targetName = macLabel)
            val attempt3 = tryConnectOnce(
                appCtx = appCtx,
                label = "Insecure-SDP",
                macAddress = macAddress,
                macLabel = macLabel,
                timeoutMs = INSECURE_CONNECT_TIMEOUT_MS
            ) { device.createInsecureRfcommSocketToServiceRecord(uuid) }
            if (attempt3.isSuccess) return attempt3.getOrThrow()
            if (attempt3.exceptionOrNull() is CancellationException || connectCancelRequested) {
                throw attempt3.exceptionOrNull() ?: CancellationException("已取消蓝牙连接")
            }

            throw IllegalStateException("蓝牙建连失败：请确认 Mac 端已打开 MacToAndroid 并处于「蓝牙直连」模式；若仍连不上，请在手机与 Mac 蓝牙设置中双端「忽略此设备」后重新配对")
        }

        throw firstErr ?: IllegalStateException("蓝牙 Socket 连接失败")
    }

    @SuppressLint("MissingPermission")
    private suspend fun awaitSdpRefresh(
        appCtx: Context,
        device: BluetoothDevice,
        targetUuid: UUID,
        timeoutMs: Long = 3_500L
    ) {
        val deferred = CompletableDeferred<Boolean>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != BluetoothDevice.ACTION_UUID) return
                val changedDev = extractBluetoothDevice(intent) ?: return
                if (!changedDev.address.equals(device.address, ignoreCase = true)) return
                val uuids = runCatching { changedDev.uuids?.map { it.uuid }.orEmpty() }.getOrDefault(emptyList())
                deferred.complete(uuids.any { it == targetUuid })
            }
        }
        ContextCompat.registerReceiver(
            appCtx,
            receiver,
            IntentFilter(BluetoothDevice.ACTION_UUID),
            ContextCompat.RECEIVER_EXPORTED
        )
        try {
            val started = runCatching { device.fetchUuidsWithSdp() }.getOrDefault(false)
            if (!started) {
                delay(800L)
                return
            }
            val matched = withTimeoutOrNull(timeoutMs) { deferred.await() }
            appendDiag(
                appCtx,
                "2/5 SDP 端口刷新结果：" + when (matched) {
                    true -> "已同步 Mac 最新蓝牙通道"
                    false -> "已收到远端服务列表，继续重试"
                    null -> "等待 ACTION_UUID 超时（${timeoutMs}ms），继续重试"
                }
            )
            delay(250L)
        } finally {
            runCatching { appCtx.unregisterReceiver(receiver) }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun tryConnectOnce(
        appCtx: Context,
        label: String,
        macAddress: String,
        macLabel: String,
        timeoutMs: Long,
        socketFactory: () -> BluetoothSocket
    ): Result<Triple<BluetoothSocket, Long, String>> {
        if (connectCancelRequested) {
            return Result.failure(CancellationException("已取消蓝牙连接"))
        }
        val socket = runCatching { socketFactory() }.getOrElse { err ->
            appendDiag(appCtx, "2/5 [$label] 创建 Socket 失败：${err.message ?: err.javaClass.simpleName}")
            return Result.failure(err)
        }

        pendingConnectSocket = socket
        appendDiag(appCtx, "2/5 开始 socket.connect() [$label] -> $macLabel ($macAddress)（超时 ${timeoutMs}ms）")
        val connectStartMs = System.currentTimeMillis()
        val resultDeferred = CompletableDeferred<Result<Unit>>()
        val timedOut = AtomicBoolean(false)

        // socket.connect() 是不可中断阻塞式系统调用，必须在非结构化 IO 任务中运行，
        // 否则 withTimeoutOrNull / withContext 会死等阻塞返回，导致外部 socket.close() 永远执行不到。
        scope.launch(Dispatchers.IO) {
            val res = runCatching { socket.connect() }
            if (!resultDeferred.complete(res)) {
                runCatching { socket.close() }
            }
        }

        // 独立 watchdog：超时瞬间并发调用 socket.close() 强行打断底层阻塞，并立即唤醒等待协程。
        val watchdog = scope.launch {
            delay(timeoutMs)
            if (timedOut.compareAndSet(false, true) && !resultDeferred.isCompleted) {
                runCatching { socket.close() }
                resultDeferred.complete(
                    Result.failure(IllegalStateException("蓝牙 Socket 连接超时，请确认 Mac 端蓝牙服务已就绪"))
                )
            }
        }

        val connectOutcome = try {
            resultDeferred.await()
        } catch (ce: CancellationException) {
            runCatching { socket.close() }
            appendDiag(appCtx, "2/5 socket.connect() [$label] 已取消")
            throw ce
        } finally {
            watchdog.cancel()
            if (pendingConnectSocket === socket) {
                pendingConnectSocket = null
            }
        }

        val connectCostMs = System.currentTimeMillis() - connectStartMs
        return when {
            timedOut.get() -> {
                appendDiag(appCtx, "2/5 socket.connect() [$label] 超时（${connectCostMs}ms），已强制关闭打断")
                AppLogger.log(appCtx, "BtClient", "蓝牙 Socket 连接超时 [$label]（${timeoutMs}ms）：$macLabel ($macAddress)")
                runCatching { socket.close() }
                Result.failure(IllegalStateException("蓝牙 Socket 连接超时，请确认 Mac 端蓝牙服务已就绪"))
            }
            connectCancelRequested -> {
                appendDiag(appCtx, "2/5 socket.connect() [$label] 已手动取消（${connectCostMs}ms）")
                runCatching { socket.close() }
                Result.failure(CancellationException("已取消蓝牙连接"))
            }
            connectOutcome.isFailure -> {
                val err = connectOutcome.exceptionOrNull() ?: IllegalStateException("蓝牙 Socket 连接失败")
                appendDiag(appCtx, "2/5 socket.connect() [$label] 失败（${connectCostMs}ms）：${err.message ?: "unknown"}")
                runCatching { socket.close() }
                Result.failure(err)
            }
            else -> Result.success(Triple(socket, connectCostMs, label))
        }
    }

    /**
     * 只有收到 Mac 端返回 status == "ok" 的 handshake_response 后才调用：
     * 正式把 isConnected 置为 true 并启动前台保活通知，代表业务连通性已确认。
     */
    fun markHandshakeConfirmed(context: Context, macName: String) {
        val appCtx = context.applicationContext
        socketReadyButUnconfirmed = false
        _isConnected.value = true
        _connectedMacName.value = macName
        BluetoothForegroundService.start(appCtx, macName)
        AppLogger.log(appCtx, "BtClient", "蓝牙业务握手已确认，正式标记为已连接：$macName")
    }

    /**
     * 握手失败、超时或被拒时调用：彻底清理物理 Socket 与状态，不残留假连接。
     * 若传入 expectedSessionId，仅当会话代际匹配时才清理，防止旧失败任务误杀新建立的连接。
     */
    fun markHandshakeFailed(context: Context, reason: String, expectedSessionId: Long? = null) {
        val appCtx = context.applicationContext
        if (expectedSessionId != null && expectedSessionId != sessionGen.get()) {
            return
        }
        socketReadyButUnconfirmed = false
        AppLogger.log(appCtx, "BtClient", "蓝牙业务握手未确认，清理连接：$reason")
        closeCurrentSocket(appCtx, notifyDisconnect = true)
    }

    /**
     * 鉴权被拒或令牌失效时调用：停止一切自动重连并清理物理连接，等待用户手动重新发起配对。
     */
    fun markAuthRejected(context: Context, reason: String, expectedSessionId: Long? = null) {
        val appCtx = context.applicationContext
        if (expectedSessionId != null && expectedSessionId != sessionGen.get()) {
            return
        }
        manualDisconnected = true
        reconnectJob?.cancel()
        reconnectJob = null
        markHandshakeFailed(appCtx, reason, expectedSessionId)
    }

    /**
     * 立即中止正在进行中的蓝牙建连/配对/握手，并发关闭阻塞中的 Socket 并复位进度条。
     */
    fun cancelConnect(context: Context, reason: String = "用户取消蓝牙连接") {
        val appCtx = context.applicationContext
        val hasActiveAttempt = pendingConnectSocket != null || activeConnectJob?.isActive == true || _connectStage.value.active
        connectCancelRequested = true
        reconnectJob?.cancel()
        reconnectJob = null
        val pending = pendingConnectSocket
        pendingConnectSocket = null
        runCatching { pending?.close() }
        activeConnectJob?.cancel(CancellationException(reason))
        _activePairingCode.value = null
        resetConnectStage()
        if (hasActiveAttempt) {
            appendDiag(appCtx, "已中止蓝牙连接：$reason")
        }
    }

    fun disconnect(context: Context) {
        val appCtx = context.applicationContext
        manualDisconnected = true
        cancelConnect(appCtx, reason = "手动断开或切换传输模式")
        closeCurrentSocket(appCtx, notifyDisconnect = true)
    }

    fun sendJsonFireAndForget(json: String): Boolean {
        val out = activeOutput ?: return false
        // 握手阶段 _isConnected 仍为 false（物理通道已就绪但业务未确认），
        // 这里必须允许发送，否则握手请求本身永远发不出去。改为检查物理 Socket 是否存在。
        if (!_isConnected.value && !socketReadyButUnconfirmed) return false
        return runCatching {
            synchronized(writeLock) {
                BluetoothFrameCodec.writeFrame(out, BluetoothFrameCodec.FRAME_JSON, json.toByteArray(Charsets.UTF_8))
            }
            true
        }.getOrDefault(false)
    }

    suspend fun sendJsonAndAwait(
        reqId: String,
        json: String,
        timeoutMs: Long = 5_000L
    ): String? = withContext(Dispatchers.IO) {
        val deferred = CompletableDeferred<String>()
        pendingReplies[reqId] = deferred
        try {
            val sent = sendJsonFireAndForget(json)
            if (!sent) return@withContext null
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            pendingReplies.remove(reqId)
        }
    }

    /**
     * 通过蓝牙 RFCOMM 分片发送文件到 Mac（单文件上限 20 MB）：
     * 帧顺序：FRAME_FILE_HEADER(0x02) -> N * FRAME_FILE_CHUNK(0x03) -> 等待 Mac 回传 FRAME_FILE_ACK(0x04)。
     */
    suspend fun sendFileStream(
        context: Context,
        fileName: String,
        fileSize: Long,
        fromDevice: String,
        deviceId: String?,
        authToken: String?,
        inputStream: java.io.InputStream,
        onProgress: (sentBytes: Long) -> Unit = {}
    ): Result<String?> = withContext(Dispatchers.IO) {
        if (!_isConnected.value || activeOutput == null) {
            return@withContext Result.failure(IllegalStateException("蓝牙未连接到 Mac，请先在首页建立蓝牙直连"))
        }
        if (fileSize < 0L || fileSize > MAX_BT_FILE_BYTES) {
            val maxMb = MAX_BT_FILE_BYTES / (1024 * 1024)
            return@withContext Result.failure(IllegalStateException("蓝牙单文件上限为 ${maxMb}MB，大文件请切换局域网 Wi-Fi 模式"))
        }

        val appCtx = context.applicationContext
        fileSendMutex.withLock {
            val out = activeOutput
                ?: return@withLock Result.failure(IllegalStateException("蓝牙输出通道不可用"))
            val transferId = UUID.randomUUID().toString()
            val ackDeferred = CompletableDeferred<String>()
            pendingFileAcks[transferId] = ackDeferred

            try {
                val useDeflate = shouldCompressFile(fileName) && fileSize >= 512L
                val headerJson = JSONObject().apply {
                    put("transferId", transferId)
                    put("fileName", fileName)
                    put("fileSize", fileSize)
                    put("fromDevice", fromDevice)
                    put("encoding", if (useDeflate) "deflate" else "raw")
                    if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
                    if (!authToken.isNullOrBlank()) put("authToken", authToken)
                }.toString()

                synchronized(writeLock) {
                    BluetoothFrameCodec.writeFrame(
                        out = out,
                        type = BluetoothFrameCodec.FRAME_FILE_HEADER,
                        payload = headerJson.toByteArray(Charsets.UTF_8),
                        flush = true
                    )
                }

                val readBuffer = ByteArray(BT_FILE_CHUNK_BYTES)
                val reusableFrameBuf = ByteArray(5 + BT_FILE_CHUNK_BYTES + 8 * 1024)
                var sentTotal = 0L
                var wireBytesTotal = 0L
                var lastProgressAt = 0L
                while (sentTotal < fileSize) {
                    val toRead = minOf(readBuffer.size.toLong(), fileSize - sentTotal).toInt()
                    val read = inputStream.read(readBuffer, 0, toRead)
                    if (read <= 0) break

                    val chunkData: ByteArray
                    val chunkLen: Int
                    if (useDeflate) {
                        val compressed = deflateRaw(readBuffer, read)
                        chunkData = compressed
                        chunkLen = compressed.size
                    } else {
                        chunkData = readBuffer
                        chunkLen = read
                    }

                    synchronized(writeLock) {
                        BluetoothFrameCodec.writeFrame(
                            out = out,
                            type = BluetoothFrameCodec.FRAME_FILE_CHUNK,
                            payload = chunkData,
                            length = chunkLen,
                            flush = false,
                            reusableBuffer = reusableFrameBuf
                        )
                    }
                    sentTotal += read
                    wireBytesTotal += chunkLen
                    val now = System.currentTimeMillis()
                    if (now - lastProgressAt >= 150L || sentTotal >= fileSize) {
                        lastProgressAt = now
                        onProgress(sentTotal)
                    }
                }
                synchronized(writeLock) {
                    out.flush()
                }

                val rawAck = withTimeoutOrNull(30_000L) { ackDeferred.await() }
                    ?: return@withLock Result.failure(IllegalStateException("等待 Mac 端蓝牙文件接收确认超时"))
                val ackObj = runCatching { JSONObject(rawAck) }.getOrNull()
                val status = ackObj?.optString("status", "error") ?: "error"
                if (status == "ok") {
                    val savedPath = ackObj?.optString("savedPath").takeIf { !it.isNullOrBlank() }
                    val ratioHint = if (useDeflate && fileSize > 0L) {
                        "（压缩后 ${wireBytesTotal * 100 / fileSize}%）"
                    } else ""
                    AppLogger.log(appCtx, "BtFile", "蓝牙文件发送完成：$fileName ($fileSize bytes)$ratioHint")
                    Result.success(savedPath)
                } else {
                    val msg = ackObj?.optString("message").takeIf { !it.isNullOrBlank() } ?: "Mac 端拒绝或保存失败"
                    Result.failure(IllegalStateException(msg))
                }
            } catch (err: Exception) {
                AppLogger.log(appCtx, "BtFile", "蓝牙文件发送异常：${err.message}", err)
                Result.failure(err)
            } finally {
                pendingFileAcks.remove(transferId)
            }
        }
    }

    private fun shouldCompressFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val alreadyCompressed = setOf(
            "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "avif",
            "mp4", "mov", "mkv", "avi", "webm", "m4v",
            "mp3", "aac", "m4a", "ogg", "opus", "flac",
            "zip", "rar", "7z", "gz", "bz2", "xz", "zst", "apk", "dmg"
        )
        return ext.isNotEmpty() && ext !in alreadyCompressed
    }

    /**
     * 使用 RFC 1951 裸 Deflate（nowrap=true）快速压缩单个分片，与 macOS NSData.decompressed(using: .zlib) 字节级对齐。
     */
    private fun deflateRaw(input: ByteArray, length: Int): ByteArray {
        val deflater = java.util.zip.Deflater(java.util.zip.Deflater.BEST_SPEED, true)
        return try {
            deflater.setInput(input, 0, length)
            deflater.finish()
            val out = java.io.ByteArrayOutputStream((length / 2).coerceAtLeast(256))
            val tmp = ByteArray(8 * 1024)
            while (!deflater.finished()) {
                val count = deflater.deflate(tmp)
                if (count > 0) out.write(tmp, 0, count) else break
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun startReadLoop(
        appCtx: Context,
        socket: BluetoothSocket,
        macAddress: String,
        macLabel: String
    ) {
        readJob?.cancel()
        readJob = scope.launch {
            try {
                val input = socket.inputStream
                // 注意：握手阶段 _isConnected 仍为 false（业务未确认），
                // 读循环绝不能依赖 _isConnected，否则永远读不到握手响应、必然超时。
                // 改为依赖 activeSocket 的身份与底层 socket 的真实连接状态。
                while (activeSocket === socket && socket.isConnected) {
                    val frame = BluetoothFrameCodec.readFrame(input)
                    if (frame == null) {
                        appendDiag(appCtx, "读循环收到 EOF（对端关闭连接）")
                        break
                    }
                    appendDiag(appCtx, "读循环收到帧 type=${frame.first} len=${frame.second.size}")
                    when (frame.first) {
                        BluetoothFrameCodec.FRAME_JSON -> {
                            val raw = frame.second.toString(Charsets.UTF_8).trim()
                            if (raw.isNotEmpty()) {
                                handleIncomingJson(appCtx, raw)
                            }
                        }
                        BluetoothFrameCodec.FRAME_FILE_ACK -> {
                            val raw = frame.second.toString(Charsets.UTF_8).trim()
                            if (raw.isNotEmpty()) {
                                handleIncomingFileAck(raw)
                            }
                        }
                    }
                }
            } catch (err: Exception) {
                if (!manualDisconnected) {
                    appendDiag(appCtx, "读循环异常中断：${err.javaClass.simpleName}: ${err.message}")
                    AppLogger.log(appCtx, "BtClient", "蓝牙 RFCOMM 读取中断：${err.message}")
                }
            } finally {
                if (activeSocket === socket) {
                    closeCurrentSocket(appCtx, notifyDisconnect = true)
                    scheduleReconnectIfNeeded(appCtx, macAddress, macLabel)
                }
            }
        }
    }

    private fun handleIncomingJson(appCtx: Context, raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val type = obj.optString("type", "")
        val reqId = obj.optString("reqId").takeIf { it.isNotBlank() }

        if (reqId != null && (type == Protocol.TYPE_HANDSHAKE_RESPONSE || type == Protocol.TYPE_HEARTBEAT_RESPONSE || type.isEmpty())) {
            pendingReplies.remove(reqId)?.complete(raw)
            return
        }

        if (type == Protocol.TYPE_CLIPBOARD_SYNC || type == Protocol.TYPE_CALL_ACTION) {
            scope.launch {
                val ack = CommandExecutor.handleIncomingJson(appCtx, raw)
                sendJsonFireAndForget(ack.toJson())
            }
        }
    }

    private fun handleIncomingFileAck(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val transferId = obj.optString("transferId").takeIf { it.isNotBlank() }
        if (transferId != null) {
            pendingFileAcks.remove(transferId)?.complete(raw)
        } else {
            val firstKey = pendingFileAcks.keys.firstOrNull() ?: return
            pendingFileAcks.remove(firstKey)?.complete(raw)
        }
    }

    private fun closeCurrentSocket(appCtx: Context, notifyDisconnect: Boolean) {
        val socket = activeSocket
        activeSocket = null
        activeOutput = null
        socketReadyButUnconfirmed = false
        runCatching { socket?.close() }
        if (notifyDisconnect) {
            _isConnected.value = false
            _connectedMacName.value = null
            _connectedMacAddress.value = null
            BluetoothForegroundService.stop(appCtx)
        }
        val keys = pendingReplies.keys.toList()
        for (k in keys) {
            pendingReplies.remove(k)?.cancel()
        }
        val fileAckKeys = pendingFileAcks.keys.toList()
        for (k in fileAckKeys) {
            pendingFileAcks.remove(k)?.cancel()
        }
    }

    private fun scheduleReconnectIfNeeded(appCtx: Context, macAddress: String, macLabel: String) {
        if (manualDisconnected) return
        val store = ConnectionStore(appCtx)
        val mode = store.transportMode()
        if (mode != TransportMode.BLUETOOTH_ONLY) return

        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val delays = longArrayOf(3_000L, 10_000L, 30_000L, 60_000L)
            var attempt = 0
            while (!manualDisconnected && !_isConnected.value) {
                val waitMs = delays[attempt.coerceAtMost(delays.lastIndex)]
                delay(waitMs)
                attempt++
                if (manualDisconnected) break
                val currentMode = store.transportMode()
                if (currentMode != TransportMode.BLUETOOTH_ONLY) break
                // 仅允许在持有有效 Token 时免密自动重连，绝不在后台触发陌生设备配对弹窗
                if (store.tokenForBluetooth(macAddress).isNullOrBlank()) break
                if (isConnecting()) continue
                appendDiag(appCtx, "断线自动重连（第 $attempt 次）-> $macLabel")
                val res = TransportRouter.handshakeViaBluetooth(
                    context = appCtx,
                    macAddress = macAddress,
                    macLabel = macLabel,
                    pairingCode = "000000",
                    isUserInitiated = false
                )
                if (res.isSuccess) {
                    HeartbeatManager.triggerNow()
                    break
                }
            }
        }
    }
}
