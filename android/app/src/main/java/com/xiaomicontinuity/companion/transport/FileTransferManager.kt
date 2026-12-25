package com.xiaomicontinuity.companion.transport

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.xiaomicontinuity.companion.protocol.Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

enum class FileTransferState {
    IN_PROGRESS,
    COMPLETED,
    FAILED
}

data class FileTransferRecord(
    val id: String = UUID.randomUUID().toString(),
    val isIncoming: Boolean,
    val peerDevice: String,
    val fileName: String,
    val totalBytes: Long,
    val transferredBytes: Long = 0L,
    val state: FileTransferState = FileTransferState.IN_PROGRESS,
    val errorMessage: String? = null,
    val savedUri: Uri? = null,
    val savedLocationLabel: String? = null,
    val mimeType: String? = null,
    val timestampMillis: Long = System.currentTimeMillis()
) {
    val progress: Float
        get() = if (totalBytes <= 0L) {
            if (state == FileTransferState.COMPLETED) 1f else 0f
        } else {
            (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        }
}

/**
 * 局域网文件流式互传（TCP 38901）：
 * - 发送：通过 SAF ContentResolver 读取任意选中的文件，分块（64 KB）直传到 Mac。
 * - 接收：监听 TCP 38901，先流式写入缓存 `.part` 临时文件，校验收满后发布至
 *   `Download/XiaomiContinuity`（Android 10+ 走 MediaStore.Downloads，无需额外存储权限）。
 */
class FileTransferManager {
    private val chunkSize = 64 * 1024

    /**
     * 直接发送应用本地文件（例如诊断日志）到 Mac（复用 TCP 38901 文件直传协议）。
     */
    suspend fun sendLocalFile(
        file: File,
        targetAddress: InetAddress,
        targetLabel: String,
        fromDevice: String,
        deviceId: String? = null,
        authToken: String? = null,
        mimeType: String = "text/plain",
        port: Int = Protocol.FILE_PORT,
        onRecordUpdate: (FileTransferRecord) -> Unit = {}
    ): Result<FileTransferRecord> = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() == 0L) {
            return@withContext Result.failure(IllegalStateException("日志文件为空或不存在"))
        }
        val fileName = file.name
        val fileSize = file.length()
        var record = FileTransferRecord(
            isIncoming = false,
            peerDevice = targetLabel,
            fileName = fileName,
            totalBytes = fileSize,
            transferredBytes = 0L,
            state = FileTransferState.IN_PROGRESS,
            mimeType = mimeType
        )
        onRecordUpdate(record)
        try {
            FileInputStream(file).use { stream ->
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(targetAddress, port), 5000)
                    val output = socket.getOutputStream()

                    val header = Protocol.FileTransferHeader(
                        deviceId = deviceId,
                        authToken = authToken,
                        fromDevice = fromDevice,
                        fileName = fileName,
                        fileSize = fileSize,
                        mimeType = mimeType
                    )
                    output.write((header.toJson() + "\n").toByteArray(Charsets.UTF_8))

                    val buffer = ByteArray(chunkSize)
                    var sent = 0L
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        sent += read
                    }
                    output.flush()

                    socket.soTimeout = 10_000
                    val ackLine = readLineUtf8(socket.getInputStream())
                    val ack = ackLine?.let { runCatching { Protocol.FileTransferAck.fromJson(it) }.getOrNull() }
                    if (ack != null && ack.status != "ok") {
                        val failed = record.copy(
                            state = FileTransferState.FAILED,
                            errorMessage = ack.message ?: "对方拒绝或保存失败"
                        )
                        onRecordUpdate(failed)
                        return@withContext Result.failure(IllegalStateException(failed.errorMessage))
                    }

                    val completed = record.copy(
                        transferredBytes = fileSize,
                        state = FileTransferState.COMPLETED
                    )
                    onRecordUpdate(completed)
                    Result.success(completed)
                }
            }
        } catch (e: Exception) {
            val failed = record.copy(
                state = FileTransferState.FAILED,
                errorMessage = e.message ?: e.javaClass.simpleName
            )
            onRecordUpdate(failed)
            Result.failure(e)
        }
    }

    /**
     * 通过经典蓝牙 RFCOMM 发送本地文件（如诊断日志）到 Mac（单文件上限 20 MB）。
     */
    suspend fun sendLocalFileViaBluetooth(
        context: Context,
        file: File,
        targetLabel: String,
        fromDevice: String,
        deviceId: String? = null,
        authToken: String? = null,
        mimeType: String = "text/plain",
        onRecordUpdate: (FileTransferRecord) -> Unit = {}
    ): Result<FileTransferRecord> = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() == 0L) {
            return@withContext Result.failure(IllegalStateException("日志文件为空或不存在"))
        }
        val fileName = file.name
        val fileSize = file.length()
        var record = FileTransferRecord(
            isIncoming = false,
            peerDevice = "$targetLabel · 蓝牙",
            fileName = fileName,
            totalBytes = fileSize,
            transferredBytes = 0L,
            state = FileTransferState.IN_PROGRESS,
            mimeType = mimeType
        )
        onRecordUpdate(record)
        try {
            FileInputStream(file).use { stream ->
                val sendRes = BluetoothRfcommClient.sendFileStream(
                    context = context,
                    fileName = fileName,
                    fileSize = fileSize,
                    fromDevice = fromDevice,
                    deviceId = deviceId,
                    authToken = authToken,
                    inputStream = stream,
                    onProgress = { sent ->
                        record = record.copy(transferredBytes = sent)
                        onRecordUpdate(record)
                    }
                )
                if (sendRes.isFailure) {
                    val err = sendRes.exceptionOrNull() ?: IllegalStateException("蓝牙文件发送失败")
                    val failed = record.copy(
                        state = FileTransferState.FAILED,
                        errorMessage = err.message ?: err.javaClass.simpleName
                    )
                    onRecordUpdate(failed)
                    return@withContext Result.failure(err)
                }
                val completed = record.copy(
                    transferredBytes = fileSize,
                    state = FileTransferState.COMPLETED,
                    savedLocationLabel = sendRes.getOrNull()
                )
                onRecordUpdate(completed)
                Result.success(completed)
            }
        } catch (e: Exception) {
            val failed = record.copy(
                state = FileTransferState.FAILED,
                errorMessage = e.message ?: e.javaClass.simpleName
            )
            onRecordUpdate(failed)
            Result.failure(e)
        }
    }

    /**
     * 通过经典蓝牙 RFCOMM 发送用户从 SAF 选择的文件到 Mac（单文件上限 20 MB）。
     */
    suspend fun sendFileViaBluetooth(
        context: Context,
        uri: Uri,
        targetLabel: String,
        fromDevice: String,
        deviceId: String? = null,
        authToken: String? = null,
        onRecordUpdate: (FileTransferRecord) -> Unit
    ): Result<FileTransferRecord> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var fileName = "shared_file"
        var fileSize = -1L
        val mimeType = resolver.getType(uri)

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { fileName = it }
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    fileSize = cursor.getLong(sizeIdx)
                }
            }
        }

        var tempFile: File? = null
        try {
            if (fileSize < 0L) {
                val cached = File(context.cacheDir, "bt_send_${UUID.randomUUID()}.tmp")
                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(cached).use { output ->
                        input.copyTo(output, chunkSize)
                    }
                } ?: return@withContext Result.failure(IllegalStateException("无法读取所选文件"))
                tempFile = cached
                fileSize = cached.length()
            }

            var record = FileTransferRecord(
                isIncoming = false,
                peerDevice = "$targetLabel · 蓝牙",
                fileName = fileName,
                totalBytes = fileSize,
                transferredBytes = 0L,
                state = FileTransferState.IN_PROGRESS,
                savedUri = uri,
                mimeType = mimeType
            )
            onRecordUpdate(record)

            val inputStream: InputStream = tempFile?.let { FileInputStream(it) }
                ?: resolver.openInputStream(uri)
                ?: run {
                    val failed = record.copy(state = FileTransferState.FAILED, errorMessage = "无法打开文件流")
                    onRecordUpdate(failed)
                    return@withContext Result.failure(IllegalStateException("无法打开文件流"))
                }

            inputStream.use { stream ->
                val sendRes = BluetoothRfcommClient.sendFileStream(
                    context = context,
                    fileName = fileName,
                    fileSize = fileSize,
                    fromDevice = fromDevice,
                    deviceId = deviceId,
                    authToken = authToken,
                    inputStream = stream,
                    onProgress = { sent ->
                        record = record.copy(transferredBytes = sent)
                        onRecordUpdate(record)
                    }
                )
                if (sendRes.isFailure) {
                    val err = sendRes.exceptionOrNull() ?: IllegalStateException("蓝牙文件发送失败")
                    val failed = record.copy(
                        state = FileTransferState.FAILED,
                        errorMessage = err.message ?: err.javaClass.simpleName
                    )
                    onRecordUpdate(failed)
                    return@withContext Result.failure(err)
                }
                val completed = record.copy(
                    transferredBytes = fileSize,
                    state = FileTransferState.COMPLETED,
                    savedLocationLabel = sendRes.getOrNull()
                )
                onRecordUpdate(completed)
                Result.success(completed)
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { tempFile?.delete() }
        }
    }

    suspend fun sendFile(
        context: Context,
        uri: Uri,
        targetAddress: InetAddress,
        targetLabel: String,
        fromDevice: String,
        deviceId: String? = null,
        authToken: String? = null,
        port: Int = Protocol.FILE_PORT,
        onRecordUpdate: (FileTransferRecord) -> Unit
    ): Result<FileTransferRecord> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var fileName = "shared_file"
        var fileSize = -1L
        val mimeType = resolver.getType(uri)

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { fileName = it }
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    fileSize = cursor.getLong(sizeIdx)
                }
            }
        }

        // 若内容提供者未给出精确大小，先流式落到缓存文件以拿到准确字节数
        var tempFile: File? = null
        try {
            if (fileSize < 0L) {
                val cached = File(context.cacheDir, "send_${UUID.randomUUID()}.tmp")
                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(cached).use { output ->
                        input.copyTo(output, chunkSize)
                    }
                } ?: return@withContext Result.failure(IllegalStateException("无法读取所选文件"))
                tempFile = cached
                fileSize = cached.length()
            }

            var record = FileTransferRecord(
                isIncoming = false,
                peerDevice = targetLabel,
                fileName = fileName,
                totalBytes = fileSize,
                transferredBytes = 0L,
                state = FileTransferState.IN_PROGRESS,
                savedUri = uri,
                mimeType = mimeType
            )
            onRecordUpdate(record)

            val inputStream: InputStream = tempFile?.let { FileInputStream(it) }
                ?: resolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("无法打开文件流"))

            inputStream.use { stream ->
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(targetAddress, port), 5000)
                    val output = socket.getOutputStream()

                    val header = Protocol.FileTransferHeader(
                        deviceId = deviceId,
                        authToken = authToken,
                        fromDevice = fromDevice,
                        fileName = fileName,
                        fileSize = fileSize,
                        mimeType = mimeType
                    )
                    output.write((header.toJson() + "\n").toByteArray(Charsets.UTF_8))

                    val buffer = ByteArray(chunkSize)
                    var sent = 0L
                    var lastReport = 0L
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        sent += read
                        if (sent - lastReport >= 128 * 1024 || sent == fileSize) {
                            lastReport = sent
                            record = record.copy(transferredBytes = sent)
                            onRecordUpdate(record)
                        }
                    }
                    output.flush()

                    // 读取 Mac 返回的一行 ACK
                    socket.soTimeout = 10_000
                    val ackLine = readLineUtf8(socket.getInputStream())
                    val ack = ackLine?.let { runCatching { Protocol.FileTransferAck.fromJson(it) }.getOrNull() }
                    if (ack != null && ack.status != "ok") {
                        val failed = record.copy(
                            state = FileTransferState.FAILED,
                            errorMessage = ack.message ?: "对方拒绝或保存失败"
                        )
                        onRecordUpdate(failed)
                        return@withContext Result.failure(IllegalStateException(failed.errorMessage))
                    }

                    val completed = record.copy(
                        transferredBytes = fileSize,
                        state = FileTransferState.COMPLETED
                    )
                    onRecordUpdate(completed)
                    Result.success(completed)
                }
            }
        } catch (e: Exception) {
            val failed = FileTransferRecord(
                isIncoming = false,
                peerDevice = targetLabel,
                fileName = fileName,
                totalBytes = maxOf(0L, fileSize),
                state = FileTransferState.FAILED,
                errorMessage = e.message ?: "发送失败"
            )
            onRecordUpdate(failed)
            Result.failure(e)
        } finally {
            tempFile?.delete()
        }
    }

    fun startReceiver(
        context: Context,
        scope: CoroutineScope,
        port: Int = Protocol.FILE_PORT,
        onServerState: (Boolean, String?) -> Unit,
        onRecordUpdate: (FileTransferRecord) -> Unit
    ): Job {
        val appContext = context.applicationContext
        return scope.launch(Dispatchers.IO) {
            var serverSocket: ServerSocket? = null
            try {
                serverSocket = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
                onServerState(true, null)

                while (isActive) {
                    val client = serverSocket.accept()
                    launch(Dispatchers.IO) {
                        handleIncomingClient(appContext, client, onRecordUpdate)
                    }
                }
            } catch (e: Exception) {
                if (isActive) {
                    onServerState(false, e.message)
                }
            } finally {
                runCatching { serverSocket?.close() }
                onServerState(false, null)
            }
        }
    }

    private fun handleIncomingClient(
        context: Context,
        socket: Socket,
        onRecordUpdate: (FileTransferRecord) -> Unit
    ) {
        var partFile: File? = null
        var record: FileTransferRecord? = null
        try {
            socket.use { client ->
                val input = client.getInputStream()
                val output = client.getOutputStream()

                val headerLine = readLineUtf8(input)
                    ?: throw IllegalStateException("连接已关闭，未收到文件头")
                val header = Protocol.FileTransferHeader.fromJson(headerLine)
                val safeName = sanitizeFileName(header.fileName)

                record = FileTransferRecord(
                    isIncoming = true,
                    peerDevice = header.fromDevice,
                    fileName = safeName,
                    totalBytes = header.fileSize,
                    transferredBytes = 0L,
                    state = FileTransferState.IN_PROGRESS,
                    mimeType = header.mimeType
                )
                onRecordUpdate(record!!)

                val staged = File(context.cacheDir, "recv_${UUID.randomUUID()}.part")
                partFile = staged

                FileOutputStream(staged).use { fos ->
                    val buffer = ByteArray(chunkSize)
                    var remaining = header.fileSize
                    var received = 0L
                    var lastReport = 0L
                    while (remaining > 0L) {
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = input.read(buffer, 0, toRead)
                        if (read <= 0) {
                            throw IllegalStateException("连接提前断开（已收 $received / ${header.fileSize} 字节）")
                        }
                        fos.write(buffer, 0, read)
                        received += read
                        remaining -= read
                        if (received - lastReport >= 128 * 1024 || remaining == 0L) {
                            lastReport = received
                            record = record!!.copy(transferredBytes = received)
                            onRecordUpdate(record!!)
                        }
                    }
                    fos.flush()
                }

                val (savedUri, savedLabel) = publishReceivedFile(
                    context = context,
                    partFile = staged,
                    fileName = safeName,
                    mimeType = header.mimeType
                )
                staged.delete()
                partFile = null

                val ack = Protocol.FileTransferAck(status = "ok")
                output.write((ack.toJson() + "\n").toByteArray(Charsets.UTF_8))
                output.flush()

                record = record!!.copy(
                    transferredBytes = header.fileSize,
                    state = FileTransferState.COMPLETED,
                    savedUri = savedUri,
                    savedLocationLabel = savedLabel
                )
                onRecordUpdate(record!!)
            }
        } catch (e: Exception) {
            partFile?.delete()
            record?.let {
                onRecordUpdate(
                    it.copy(
                        state = FileTransferState.FAILED,
                        errorMessage = e.message ?: "接收失败"
                    )
                )
            }
            runCatching {
                val ack = Protocol.FileTransferAck(status = "error", message = e.message)
                socket.getOutputStream().write((ack.toJson() + "\n").toByteArray(Charsets.UTF_8))
                socket.getOutputStream().flush()
            }
        }
    }

    private fun publishReceivedFile(
        context: Context,
        partFile: File,
        fileName: String,
        mimeType: String?
    ): Pair<Uri?, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType ?: "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/AndroidToMac")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法在系统下载目录创建文件")
            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    FileInputStream(partFile).use { input ->
                        input.copyTo(out, chunkSize)
                    }
                } ?: throw IllegalStateException("无法写入系统下载目录")
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(itemUri, doneValues, null, null)
                return itemUri to "Download/AndroidToMac/$fileName"
            } catch (e: Exception) {
                resolver.delete(itemUri, null, null)
                throw e
            }
        } else {
            val baseDir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                "AndroidToMac"
            )
            baseDir.mkdirs()
            val dest = File(baseDir, fileName)
            FileInputStream(partFile).use { input ->
                FileOutputStream(dest).use { out ->
                    input.copyTo(out, chunkSize)
                }
            }
            return Uri.fromFile(dest) to dest.absolutePath
        }
    }

    /**
     * 按字节读取一行 UTF-8（截至 `\n`），避免 BufferedReader 预读吞掉后续二进制文件字节。
     */
    private fun readLineUtf8(input: InputStream, maxBytes: Int = 16 * 1024): String? {
        val out = ByteArrayOutputStream()
        while (out.size() < maxBytes) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                break
            }
            if (b != '\r'.code) {
                out.write(b)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        return if (base.isEmpty() || base == "." || base == "..") "received_file" else base
    }

    companion object {
        fun getLocalIpv4Address(): String? {
            return runCatching {
                NetworkInterface.getNetworkInterfaces()?.toList()
                    ?.filter { it.isUp && !it.isLoopback }
                    ?.flatMap { it.inetAddresses.toList() }
                    ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                    ?.hostAddress
            }.getOrNull()
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format("%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format("%.2f MB", mb)
            return String.format("%.2f GB", mb / 1024.0)
        }
    }
}
