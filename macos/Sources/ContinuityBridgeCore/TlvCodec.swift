import Foundation

/// Binary TLV encoder/decoder: `[tag:1B][length:2B BE][value:lenB]`.
public enum TlvCodec {
    public enum DecodeError: Error, Equatable {
        case truncatedHeader(offset: Int)
        case truncatedValue(tag: UInt8, expected: Int, available: Int)
    }

    public struct Encoder: Sendable {
        private var data = Data()

        public init() {}

        @discardableResult
        public mutating func putBytes(_ tag: ProtocolConstants.TlvTag, _ bytes: Data) -> Self {
            precondition(bytes.count <= 0xFFFF, "TLV value exceeds 65535 bytes")
            data.append(tag.rawValue)
            data.append(UInt8((bytes.count >> 8) & 0xFF))
            data.append(UInt8(bytes.count & 0xFF))
            data.append(bytes)
            return self
        }

        @discardableResult
        public mutating func putString(_ tag: ProtocolConstants.TlvTag, _ value: String) -> Self {
            putBytes(tag, Data(value.utf8))
        }

        @discardableResult
        public mutating func putByte(_ tag: ProtocolConstants.TlvTag, _ value: UInt8) -> Self {
            putBytes(tag, Data([value]))
        }

        @discardableResult
        public mutating func putBool(_ tag: ProtocolConstants.TlvTag, _ value: Bool) -> Self {
            putByte(tag, value ? 1 : 0)
        }

        @discardableResult
        public mutating func putUInt16(_ tag: ProtocolConstants.TlvTag, _ value: UInt16) -> Self {
            let bytes = [UInt8((value >> 8) & 0xFF), UInt8(value & 0xFF)]
            return putBytes(tag, Data(bytes))
        }

        @discardableResult
        public mutating func putUInt64(_ tag: ProtocolConstants.TlvTag, _ value: UInt64) -> Self {
            var big = value.bigEndian
            return putBytes(tag, Data(bytes: &big, count: MemoryLayout<UInt64>.size))
        }

        public func build() -> Data { data }
    }

    public static func decode(_ data: Data) throws -> [UInt8: Data] {
        var result: [UInt8: Data] = [:]
        var offset = data.startIndex
        while offset < data.endIndex {
            guard data.distance(from: offset, to: data.endIndex) >= 3 else {
                throw DecodeError.truncatedHeader(offset: data.distance(from: data.startIndex, to: offset))
            }
            let tag = data[offset]
            let lenHi = Int(data[data.index(offset, offsetBy: 1)])
            let lenLo = Int(data[data.index(offset, offsetBy: 2)])
            let length = (lenHi << 8) | lenLo
            offset = data.index(offset, offsetBy: 3)
            let remaining = data.distance(from: offset, to: data.endIndex)
            guard remaining >= length else {
                throw DecodeError.truncatedValue(tag: tag, expected: length, available: remaining)
            }
            let end = data.index(offset, offsetBy: length)
            result[tag] = Data(data[offset..<end])
            offset = end
        }
        return result
    }

    public static func string(_ map: [UInt8: Data], _ tag: ProtocolConstants.TlvTag) -> String? {
        guard let raw = map[tag.rawValue] else { return nil }
        return String(data: raw, encoding: .utf8)
    }

    public static func byte(_ map: [UInt8: Data], _ tag: ProtocolConstants.TlvTag) -> UInt8? {
        map[tag.rawValue]?.first
    }

    public static func bool(_ map: [UInt8: Data], _ tag: ProtocolConstants.TlvTag) -> Bool? {
        byte(map, tag).map { $0 != 0 }
    }

    public static func uint16(_ map: [UInt8: Data], _ tag: ProtocolConstants.TlvTag) -> UInt16? {
        guard let raw = map[tag.rawValue], raw.count == 2 else { return nil }
        return (UInt16(raw[raw.startIndex]) << 8) | UInt16(raw[raw.index(after: raw.startIndex)])
    }

    public static func uint64(_ map: [UInt8: Data], _ tag: ProtocolConstants.TlvTag) -> UInt64? {
        guard let raw = map[tag.rawValue], raw.count == 8 else { return nil }
        var value: UInt64 = 0
        for b in raw {
            value = (value << 8) | UInt64(b)
        }
        return value
    }
}
