package dev.continuitybridge.core

import java.util.UUID

/**
 * Canonical protocol constants synchronized with `protocol/ble_spec.md` and macOS `ProtocolConstants.swift`.
 */
object ProtocolConstants {
    const val PROTOCOL_VERSION: Byte = 0x01

    // Primary Service & Characteristics
    val SERVICE_UUID: UUID = UUID.fromString("7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A01")
    val CONTROL_CMD_UUID: UUID = UUID.fromString("7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A02")
    val CONTROL_EVENT_UUID: UUID = UUID.fromString("7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A03")
    val SYNC_TX_UUID: UUID = UUID.fromString("7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A04")
    val SYNC_RX_UUID: UUID = UUID.fromString("7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A05")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

    // Framing & MTU limits
    const val FRAME_HEADER_SIZE = 6
    const val ATT_OVERHEAD_BYTES = 3
    const val TARGET_MTU = 512
    const val FALLBACK_MTU = 185
    const val MIN_MTU = 23
    const val MAX_BLE_PAYLOAD_BYTES = 4096
    const val REASSEMBLY_TIMEOUT_MS = 5_000L
    const val DEDUPE_TTL_MS = 5_000L
    const val MAX_CHUNK_COUNT = 255

    // Apple Personal Hotspot 802.11 Vendor Specific IE (0xDD, OUI 00:17:F2)
    const val APPLE_VENDOR_IE_ID = 0xDD
    const val APPLE_VENDOR_IE_ID_EXT = 0
    val APPLE_HOTSPOT_VENDOR_IE_BYTES: ByteArray = byteArrayOf(
        0x00, 0x17, 0xF2.toByte(),
        0x06, 0x01, 0x01, 0x03, 0x01, 0x00, 0x00
    )
    const val DEFAULT_HOTSPOT_TIMEOUT_MS = 180_000L
    const val LAN_SERVER_IDLE_TIMEOUT_MS = 30_000L
    const val WIFI_NSD_SERVICE_TYPE = "_continuitybridge._tcp."
    const val WIFI_DISCOVERY_UDP_PORT = 51822
    const val WIFI_DISCOVERY_PROBE = "CONTINUITY_BRIDGE_DISCOVER_V1"

    // Wire channels for TCP Wi-Fi link
    object WireChannel {
        const val CONTROL: Byte = 0x01
        const val SYNC: Byte = 0x02
    }

    // Message Types
    object MsgType {
        const val CMD_HOTSPOT_ON: Byte = 0x01
        const val CMD_HOTSPOT_OFF: Byte = 0x02
        const val CMD_REQUEST_STATUS: Byte = 0x03
        const val CMD_START_LAN_SERVER: Byte = 0x04
        const val CMD_PING: Byte = 0x05
        const val CMD_PEER_STATUS: Byte = 0x06

        const val EVT_STATUS: Byte = 0x10
        const val EVT_HOTSPOT_READY: Byte = 0x11
        const val EVT_HOTSPOT_STOPPED: Byte = 0x12
        const val EVT_HOTSPOT_ERROR: Byte = 0x13
        const val EVT_PONG: Byte = 0x14

        const val CLIPBOARD_TEXT: Byte = 0x20
        const val OTP_EVENT: Byte = 0x21
        const val HANDOFF_URL: Byte = 0x22

        const val LAN_HANDOFF_REQ: Byte = 0x30
        const val LAN_HANDOFF_DONE: Byte = 0x31

        const val CMD_NOTIFICATION_POSTED: Byte = 0x40
        const val CMD_NOTIFICATION_REMOVED: Byte = 0x41
        const val CMD_NOTIFICATION_DISMISS: Byte = 0x42
        const val CMD_NOTIFICATION_SNAPSHOT: Byte = 0x43
    }

    // TLV Tags
    object TlvTag {
        const val HOTSPOT_STATE: Byte = 0x01
        const val SSID: Byte = 0x02
        const val PASSPHRASE: Byte = 0x03
        const val BATTERY_PCT: Byte = 0x04
        const val RSSI_DBM: Byte = 0x05
        const val SHIZUKU_OK: Byte = 0x06
        const val APPLE_IE_OK: Byte = 0x07
        const val TIMEOUT_MS: Byte = 0x08
        const val ERROR_CODE: Byte = 0x09
        const val ERROR_MSG: Byte = 0x0A
        const val DEVICE_NAME: Byte = 0x0B

        const val SOURCE_ID: Byte = 0x10
        const val SHA256: Byte = 0x11
        const val TEXT: Byte = 0x12
        const val TIMESTAMP_MS: Byte = 0x13
        const val OTP_CODE: Byte = 0x14
        const val OTP_SENDER: Byte = 0x15

        const val LAN_IP: Byte = 0x20
        const val LAN_PORT: Byte = 0x21
        const val TLS_FINGERPRINT: Byte = 0x22
        const val ONE_TIME_TOKEN: Byte = 0x23
        const val CONTENT_TYPE: Byte = 0x24
        const val BYTE_SIZE: Byte = 0x25
        const val FILE_NAME: Byte = 0x26
        const val STATUS_OK: Byte = 0x27
        const val IS_CHARGING: Byte = 0x28
        const val LAN_KEY: Byte = 0x29
        const val NOTIFICATION_ACCESS_OK: Byte = 0x2A
        const val NOTIFICATION_SYNC_ENABLED: Byte = 0x2B
        const val NOTIFICATION_JSON: Byte = 0x2C
        const val NOTIFICATION_ID: Byte = 0x2D
        const val PEER_WIFI_ON: Byte = 0x2E
        const val PEER_BLUETOOTH_ON: Byte = 0x2F
    }

    object HotspotStateCode {
        const val OFF: Byte = 0
        const val STARTING: Byte = 1
        const val ACTIVE: Byte = 2
        const val STOPPING: Byte = 3
        const val ERROR: Byte = 4
    }

    object ShizukuStatusCode {
        const val UNAVAILABLE: Byte = 0
        const val READY: Byte = 1
        const val PERMISSION_NEEDED: Byte = 2
    }

    object ErrorCode {
        const val SHIZUKU_DOWN: Byte = 1
        const val TETHER_FAILED: Byte = 2
        const val VENDOR_IE_FAILED: Byte = 3
        const val AUTH_REJECTED: Byte = 4
        const val LAN_FAILED: Byte = 5
    }
}
