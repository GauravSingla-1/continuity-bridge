import Foundation

public struct ReassembledMessage: Equatable, Sendable {
    public let version: UInt8
    public let msgType: UInt8
    public let msgId: UInt16
    public let payload: Data

    public init(version: UInt8, msgType: UInt8, msgId: UInt16, payload: Data) {
        self.version = version
        self.msgType = msgType
        self.msgId = msgId
        self.payload = payload
    }
}

/// MTU-safe 6-byte framing chunker & stateful reassembler with 5s timeout.
public final class PacketChunker: @unchecked Sendable {
    public enum ChunkError: Error, Equatable {
        case payloadExceedsBleLimit(size: Int, limit: Int)
        case tooManyChunks(count: Int)
    }

    private struct InFlightBuffer {
        let version: UInt8
        let msgType: UInt8
        let totalChunks: Int
        let createdAtMs: Int64
        var chunks: [Int: Data] = [:]
        var accumulatedBytes: Int = 0
    }

    public static let maxInFlightMessages = 64

    private let lock = NSLock()
    private let reassemblyTimeoutMs: Int64
    private let maxInFlight: Int
    private let maxAssembledBytes: Int
    private let clockMs: () -> Int64
    private var nextMsgId: UInt16 = 0
    private var inFlight: [UInt16: InFlightBuffer] = [:]

    public init(
        reassemblyTimeoutMs: Int64 = ProtocolConstants.reassemblyTimeoutMs,
        maxInFlight: Int = PacketChunker.maxInFlightMessages,
        maxAssembledBytes: Int = ProtocolConstants.maxBLEPayloadBytes,
        clockMs: @escaping () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }
    ) {
        self.reassemblyTimeoutMs = reassemblyTimeoutMs
        self.maxInFlight = max(1, maxInFlight)
        self.maxAssembledBytes = max(1, maxAssembledBytes)
        self.clockMs = clockMs
    }

    public func maxChunkPayloadSize(negotiatedMTU: Int) -> Int {
        let effective = max(negotiatedMTU - ProtocolConstants.attOverheadBytes, ProtocolConstants.frameHeaderSize + 1)
        return max(effective - ProtocolConstants.frameHeaderSize, 1)
    }

    /// Maximum single-message payload representable at the given negotiated ATT MTU.
    public func maxPayloadSize(negotiatedMTU: Int) -> Int {
        min(ProtocolConstants.maxBLEPayloadBytes, maxChunkPayloadSize(negotiatedMTU: negotiatedMTU) * ProtocolConstants.maxChunkCount)
    }

    public func shouldEscalateToLan(payloadSizeBytes: Int) -> Bool {
        payloadSizeBytes > ProtocolConstants.maxBLEPayloadBytes
    }

    public func chunk(
        msgType: UInt8,
        payload: Data,
        negotiatedMTU: Int = ProtocolConstants.targetMTU,
        msgId: UInt16? = nil,
        enforceBleLimit: Bool = true
    ) throws -> [Data] {
        if enforceBleLimit && shouldEscalateToLan(payloadSizeBytes: payload.count) {
            throw ChunkError.payloadExceedsBleLimit(size: payload.count, limit: ProtocolConstants.maxBLEPayloadBytes)
        }
        let maxChunk = maxChunkPayloadSize(negotiatedMTU: negotiatedMTU)
        let totalChunks = payload.isEmpty ? 1 : (payload.count + maxChunk - 1) / maxChunk
        guard totalChunks <= ProtocolConstants.maxChunkCount else {
            throw ChunkError.tooManyChunks(count: totalChunks)
        }

        let resolvedId: UInt16 = lock.withLock {
            if let explicit = msgId { return explicit }
            defer { nextMsgId &+= 1 }
            return nextMsgId
        }

        var frames: [Data] = []
        frames.reserveCapacity(totalChunks)
        for idx in 0..<totalChunks {
            let start = idx * maxChunk
            let end = min(start + maxChunk, payload.count)
            var frame = Data(capacity: ProtocolConstants.frameHeaderSize + (end - start))
            frame.append(ProtocolConstants.protocolVersion)
            frame.append(msgType)
            frame.append(UInt8((resolvedId >> 8) & 0xFF))
            frame.append(UInt8(resolvedId & 0xFF))
            frame.append(UInt8(idx))
            frame.append(UInt8(totalChunks))
            if !payload.isEmpty {
                let sliceStart = payload.index(payload.startIndex, offsetBy: start)
                let sliceEnd = payload.index(payload.startIndex, offsetBy: end)
                frame.append(payload[sliceStart..<sliceEnd])
            }
            frames.append(frame)
        }
        return frames
    }

    public func onFrameReceived(_ frame: Data) -> ReassembledMessage? {
        lock.withLock {
            let now = clockMs()
            evictExpiredLocked(now: now)
            guard frame.count >= ProtocolConstants.frameHeaderSize else { return nil }
            let base = frame.startIndex
            let version = frame[base]
            guard version == ProtocolConstants.protocolVersion else { return nil }
            let msgType = frame[frame.index(base, offsetBy: 1)]
            let idHi = UInt16(frame[frame.index(base, offsetBy: 2)])
            let idLo = UInt16(frame[frame.index(base, offsetBy: 3)])
            let msgId = (idHi << 8) | idLo
            let chunkIdx = Int(frame[frame.index(base, offsetBy: 4)])
            let totalChunks = Int(frame[frame.index(base, offsetBy: 5)])
            guard totalChunks > 0 && chunkIdx < totalChunks else { return nil }

            let payloadStart = frame.index(base, offsetBy: ProtocolConstants.frameHeaderSize)
            let chunkPayload = Data(frame[payloadStart..<frame.endIndex])

            if totalChunks == 1 {
                guard chunkPayload.count <= maxAssembledBytes else { return nil }
                return ReassembledMessage(version: version, msgType: msgType, msgId: msgId, payload: chunkPayload)
            }

            var buffer: InFlightBuffer
            if let existing = inFlight[msgId] {
                // Per protocol/ble_spec.md: reject conflicting totalChunks or msgType without clobbering active buffer.
                guard existing.totalChunks == totalChunks && existing.msgType == msgType else {
                    return nil
                }
                buffer = existing
            } else {
                if inFlight.count >= maxInFlight {
                    evictOldestLocked()
                }
                buffer = InFlightBuffer(version: version, msgType: msgType, totalChunks: totalChunks, createdAtMs: now)
            }

            let previousChunkLen = buffer.chunks[chunkIdx]?.count ?? 0
            let nextTotalBytes = buffer.accumulatedBytes - previousChunkLen + chunkPayload.count
            guard nextTotalBytes <= maxAssembledBytes else {
                return nil
            }
            buffer.chunks[chunkIdx] = chunkPayload
            buffer.accumulatedBytes = nextTotalBytes
            inFlight[msgId] = buffer

            guard buffer.chunks.count == buffer.totalChunks else {
                return nil
            }
            inFlight.removeValue(forKey: msgId)

            var assembled = Data()
            for i in 0..<buffer.totalChunks {
                guard let part = buffer.chunks[i] else { return nil }
                assembled.append(part)
            }
            return ReassembledMessage(version: buffer.version, msgType: buffer.msgType, msgId: msgId, payload: assembled)
        }
    }

    public func inFlightCount() -> Int {
        lock.withLock {
            evictExpiredLocked(now: clockMs())
            return inFlight.count
        }
    }

    public func clear() {
        lock.withLock { inFlight.removeAll() }
    }

    private func evictExpiredLocked(now: Int64) {
        inFlight = inFlight.filter { now - $0.value.createdAtMs < reassemblyTimeoutMs }
    }

    private func evictOldestLocked() {
        guard let oldestKey = inFlight.min(by: { $0.value.createdAtMs < $1.value.createdAtMs })?.key else { return }
        inFlight.removeValue(forKey: oldestKey)
    }
}
