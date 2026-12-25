package com.xiaomicontinuity.companion.transport

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/**
 * 蓝牙 RFCOMM 流式帧编解码器（与 macOS BluetoothFrameCodec.swift 完全对称）：
 * 帧格式：[1B FrameType][4B Big-Endian PayloadLength][Payload]
 */
object BluetoothFrameCodec {
    const val FRAME_JSON: Byte = 0x01
    const val FRAME_FILE_HEADER: Byte = 0x02
    const val FRAME_FILE_CHUNK: Byte = 0x03
    const val FRAME_FILE_ACK: Byte = 0x04

    const val MAX_FRAME_BYTES = 256 * 1024

    fun writeFrame(
        out: OutputStream,
        type: Byte,
        payload: ByteArray,
        length: Int = payload.size,
        flush: Boolean = true,
        reusableBuffer: ByteArray? = null
    ) {
        val total = 5 + length
        val frame = if (reusableBuffer != null && reusableBuffer.size >= total) {
            reusableBuffer
        } else {
            ByteArray(total)
        }
        frame[0] = type
        frame[1] = ((length ushr 24) and 0xFF).toByte()
        frame[2] = ((length ushr 16) and 0xFF).toByte()
        frame[3] = ((length ushr 8) and 0xFF).toByte()
        frame[4] = (length and 0xFF).toByte()
        if (length > 0) {
            System.arraycopy(payload, 0, frame, 5, length)
        }
        out.write(frame, 0, total)
        if (flush) {
            out.flush()
        }
    }

    fun readFrame(input: InputStream): Pair<Byte, ByteArray>? {
        val dis = DataInputStream(input)
        val type = try {
            dis.readByte()
        } catch (_: EOFException) {
            return null
        }
        val length = dis.readInt()
        if (length < 0 || length > MAX_FRAME_BYTES) {
            throw IllegalStateException("蓝牙帧长度超出上限: $length")
        }
        val payload = ByteArray(length)
        dis.readFully(payload)
        return type to payload
    }
}
