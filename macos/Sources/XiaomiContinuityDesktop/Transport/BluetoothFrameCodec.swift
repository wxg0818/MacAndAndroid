import Foundation

/// 蓝牙 RFCOMM 流式帧编解码器：
/// 帧格式：`[1B FrameType][4B Big-Endian PayloadLength][Payload]`
enum BluetoothFrameType: UInt8 {
    case jsonMessage = 0x01
    case fileHeader = 0x02
    case fileChunk = 0x03
    case fileAck = 0x04
}

enum BluetoothFrameCodec {
    static let headerSize = 5
    static let maxFrameBytes = 256 * 1024

    static func encode(type: BluetoothFrameType, payload: Data) -> Data {
        var frame = Data(capacity: headerSize + payload.count)
        frame.append(type.rawValue)
        var lengthBE = UInt32(payload.count).bigEndian
        withUnsafeBytes(of: &lengthBE) { frame.append(contentsOf: $0) }
        frame.append(payload)
        return frame
    }
}

/// 面向 RFCOMM 字节流的增量解码器（游标零搬移，自动处理粘包与拆包）。
final class BluetoothFrameDecoder {
    struct Frame {
        let type: UInt8
        let payload: Data
    }

    enum DecodeError: Error {
        case frameTooLarge(Int)
    }

    private var buffer = Data()
    private var readOffset: Int = 0
    private let compactThreshold = 64 * 1024

    func reset() {
        buffer.removeAll(keepingCapacity: false)
        readOffset = 0
    }

    func appendAndDecode(_ chunk: Data) throws -> [Frame] {
        buffer.append(chunk)
        var frames: [Frame] = []

        while (buffer.count - readOffset) >= BluetoothFrameCodec.headerSize {
            let baseIdx = buffer.startIndex + readOffset
            let typeByte = buffer[baseIdx]
            let b0 = UInt32(buffer[baseIdx + 1]) << 24
            let b1 = UInt32(buffer[baseIdx + 2]) << 16
            let b2 = UInt32(buffer[baseIdx + 3]) << 8
            let b3 = UInt32(buffer[baseIdx + 4])
            let payloadLength = Int(b0 | b1 | b2 | b3)

            if payloadLength < 0 || payloadLength > BluetoothFrameCodec.maxFrameBytes {
                reset()
                throw DecodeError.frameTooLarge(payloadLength)
            }

            let totalSize = BluetoothFrameCodec.headerSize + payloadLength
            guard (buffer.count - readOffset) >= totalSize else {
                break
            }

            let payloadStart = baseIdx + BluetoothFrameCodec.headerSize
            let payloadEnd = payloadStart + payloadLength
            let payload = Data(buffer[payloadStart..<payloadEnd])
            readOffset += totalSize
            frames.append(Frame(type: typeByte, payload: payload))
        }

        if readOffset == buffer.count {
            buffer.removeAll(keepingCapacity: true)
            readOffset = 0
        } else if readOffset >= compactThreshold {
            buffer = Data(buffer[(buffer.startIndex + readOffset)...])
            readOffset = 0
        }

        return frames
    }
}
