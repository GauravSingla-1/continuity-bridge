import Foundation

/// Canonical protocol constants synchronized with `protocol/ble_spec.md`.
public enum ProtocolConstants {
    public static let protocolVersion: UInt8 = 0x01

    public static let serviceUUIDString = "7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A01"
    public static let controlCmdUUIDString = "7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A02"
    public static let controlEventUUIDString = "7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A03"
    public static let syncTxUUIDString = "7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A04"
    public static let syncRxUUIDString = "7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A05"

    public static let frameHeaderSize = 6
    public static let attOverheadBytes = 3
    public static let targetMTU = 512
    public static let fallbackMTU = 185
    public static let minMTU = 23
    public static let maxBLEPayloadBytes = 4096
    public static let reassemblyTimeoutMs: Int64 = 5_000
    public static let dedupeTTLSeconds: TimeInterval = 5.0
    public static let maxChunkCount = 255
    public static let defaultHotspotTimeoutMs: UInt64 = 180_000

    public static let appleVendorIEBytes: [UInt8] = [
        0x00, 0x17, 0xF2, 0x06, 0x01, 0x01, 0x03, 0x01, 0x00, 0x00
    ]

    public static let ipcSocketPath = "/tmp/continuity-bridge.sock"
    public static let wifiNsdServiceType = "_continuitybridge._tcp"
    public static let wifiDiscoveryUdpPort: UInt16 = 51822
    public static let wifiDiscoveryProbe = "CONTINUITY_BRIDGE_DISCOVER_V1"

    public enum WireChannel: UInt8, Sendable {
        case control = 0x01
        case sync = 0x02
    }

    public enum MsgType: UInt8, Sendable {
        case cmdHotspotOn = 0x01
        case cmdHotspotOff = 0x02
        case cmdRequestStatus = 0x03
        case cmdStartLanServer = 0x04
        case cmdPing = 0x05
        case cmdPeerStatus = 0x06

        case evtStatus = 0x10
        case evtHotspotReady = 0x11
        case evtHotspotStopped = 0x12
        case evtHotspotError = 0x13
        case evtPong = 0x14

        case clipboardText = 0x20
        case otpEvent = 0x21
        case handoffURL = 0x22

        case lanHandoffReq = 0x30
        case lanHandoffDone = 0x31

        case cmdNotificationPosted = 0x40
        case cmdNotificationRemoved = 0x41
        case cmdNotificationDismiss = 0x42
        case cmdNotificationSnapshot = 0x43
    }

    public enum TlvTag: UInt8, Sendable {
        case hotspotState = 0x01
        case ssid = 0x02
        case passphrase = 0x03
        case batteryPct = 0x04
        case rssiDbm = 0x05
        case shizukuOk = 0x06
        case appleIeOk = 0x07
        case timeoutMs = 0x08
        case errorCode = 0x09
        case errorMsg = 0x0A
        case deviceName = 0x0B

        case sourceId = 0x10
        case sha256 = 0x11
        case text = 0x12
        case timestampMs = 0x13
        case otpCode = 0x14
        case otpSender = 0x15

        case lanIp = 0x20
        case lanPort = 0x21
        case tlsFingerprint = 0x22
        case oneTimeToken = 0x23
        case contentType = 0x24
        case byteSize = 0x25
        case fileName = 0x26
        case statusOk = 0x27
        case isCharging = 0x28
        case lanKey = 0x29
        case notificationAccessOk = 0x2A
        case notificationSyncEnabled = 0x2B
        case notificationJson = 0x2C
        case notificationId = 0x2D
        case peerWifiOn = 0x2E
        case peerBluetoothOn = 0x2F
    }

    public enum HotspotStateCode: UInt8, Sendable {
        case off = 0
        case starting = 1
        case active = 2
        case stopping = 3
        case error = 4
    }

    public enum ShizukuStatusCode: UInt8, Sendable {
        case unavailable = 0
        case ready = 1
        case permissionNeeded = 2
    }
}
