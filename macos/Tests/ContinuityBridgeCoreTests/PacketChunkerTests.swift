import ContinuityBridgeCore
import XCTest

final class PacketChunkerTests: XCTestCase {
    func testSingleAndMultiChunkOutOfOrderRoundTrip() throws {
        let chunker = PacketChunker()
        let payload = Data((0..<1200).map { UInt8($0 % 251) })

        let frames = try chunker.chunk(
            msgType: ProtocolConstants.MsgType.clipboardText.rawValue,
            payload: payload,
            negotiatedMTU: ProtocolConstants.fallbackMTU,
            msgId: 123
        )
        XCTAssertGreaterThan(frames.count, 1)

        var assembled: ReassembledMessage?
        for frame in frames.reversed() {
            assembled = chunker.onFrameReceived(frame)
        }
        XCTAssertEqual(assembled?.payload, payload)
        XCTAssertEqual(assembled?.msgId, 123)
        XCTAssertEqual(chunker.inFlightCount(), 0)
    }

    func testTimeoutEvictsIncompleteBuffer() throws {
        var now: Int64 = 1000
        let chunker = PacketChunker(reassemblyTimeoutMs: 5000, clockMs: { now })
        let payload = Data(repeating: 0x42, count: 600)
        let frames = try chunker.chunk(msgType: 0x20, payload: payload, negotiatedMTU: 185, msgId: 7)

        XCTAssertNil(chunker.onFrameReceived(frames[0]))
        XCTAssertEqual(chunker.inFlightCount(), 1)
        now += 5001
        XCTAssertEqual(chunker.inFlightCount(), 0)
    }

    func testExceeding4KBLimitThrows() {
        let chunker = PacketChunker()
        let oversized = Data(repeating: 0x01, count: ProtocolConstants.maxBLEPayloadBytes + 1)
        XCTAssertThrowsError(try chunker.chunk(msgType: 0x20, payload: oversized))
    }
}
