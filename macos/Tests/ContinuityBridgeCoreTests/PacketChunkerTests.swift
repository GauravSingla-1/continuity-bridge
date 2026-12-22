import ContinuityBridgeCore
import Foundation
import Testing

struct PacketChunkerTests {
    @Test
    func singleAndMultiChunkOutOfOrderRoundTrip() throws {
        let chunker = PacketChunker()
        let payload = Data((0..<1200).map { UInt8($0 % 251) })

        let frames = try chunker.chunk(
            msgType: ProtocolConstants.MsgType.clipboardText.rawValue,
            payload: payload,
            negotiatedMTU: ProtocolConstants.fallbackMTU,
            msgId: 123
        )
        #expect(frames.count > 1)

        var assembled: ReassembledMessage?
        for frame in frames.reversed() {
            assembled = chunker.onFrameReceived(frame)
        }
        #expect(assembled?.payload == payload)
        #expect(assembled?.msgId == 123)
        #expect(chunker.inFlightCount() == 0)
    }

    @Test
    func timeoutEvictsIncompleteBuffer() throws {
        var now: Int64 = 1000
        let chunker = PacketChunker(reassemblyTimeoutMs: 5000, clockMs: { now })
        let payload = Data(repeating: 0x42, count: 600)
        let frames = try chunker.chunk(msgType: 0x20, payload: payload, negotiatedMTU: 185, msgId: 7)

        #expect(chunker.onFrameReceived(frames[0]) == nil)
        #expect(chunker.inFlightCount() == 1)
        now += 5001
        #expect(chunker.inFlightCount() == 0)
    }

    @Test
    func exceeding4KBLimitThrows() {
        let chunker = PacketChunker()
        let oversized = Data(repeating: 0x01, count: ProtocolConstants.maxBLEPayloadBytes + 1)
        #expect(throws: (any Error).self) {
            try chunker.chunk(msgType: 0x20, payload: oversized)
        }
    }

    @Test
    func chunker150IterationsAcrossMtuSizes() throws {
        let chunker = PacketChunker()
        let mtus = [23, 64, 185, 247, 512]
        for i in 0..<150 {
            let mtu = mtus[i % mtus.count]
            let maxForMtu = min(3900, max(1, (mtu - ProtocolConstants.attOverheadBytes - 8) * 250))
            let size = (i * 29) % maxForMtu + 1
            let payload = Data((0..<size).map { UInt8(($0 &+ i) % 251) })
            let frames = try chunker.chunk(
                msgType: ProtocolConstants.MsgType.clipboardText.rawValue,
                payload: payload,
                negotiatedMTU: mtu,
                msgId: UInt16(i + 1)
            )
            var out: ReassembledMessage?
            let ordered = (i % 2 == 0) ? frames : Array(frames.reversed())
            for frame in ordered {
                out = chunker.onFrameReceived(frame)
            }
            #expect(out?.payload == payload)
            #expect(chunker.inFlightCount() == 0)
        }
    }

    @Test
    func emptyControlPayloadRoundTrip() throws {
        let chunker = PacketChunker()
        let frames = try chunker.chunk(
            msgType: ProtocolConstants.MsgType.cmdHotspotOff.rawValue,
            payload: Data(),
            negotiatedMTU: 512,
            msgId: 99
        )
        #expect(frames.count == 1)
        let assembled = chunker.onFrameReceived(frames[0])
        #expect(assembled?.msgType == ProtocolConstants.MsgType.cmdHotspotOff.rawValue)
        #expect(assembled?.payload.isEmpty == true)
    }
}
