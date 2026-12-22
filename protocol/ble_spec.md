# ContinuityBridge — Canonical BLE GATT Specification (v1)

## 1. Design Goals
- **Single bonded, encrypted BLE control plane** shared between Android (GATT Server / Peripheral) and macOS (GATT Client / Central).
- **Zero polling:** All state transitions, clipboard pushes, OTP alerts, and LAN transfer negotiations are interrupt-driven via GATT Notify / Write callbacks.
- **Hardware-offloaded low power:** Target under 1–2% daily battery impact on Android by using balanced/low-power advertising intervals, `CompanionDeviceService` presence wakeups, and BLE for payloads ≤ 4,096 bytes.
- **Strict encryption:** Every characteristic enforces bonded MITM-protected encryption (`PERMISSION_READ_ENCRYPTED_MITM` / `PERMISSION_WRITE_ENCRYPTED_MITM`). Unbonded peers are rejected at the GATT server boundary.

---

## 2. Primary Service & Characteristics

| Entity | Full 128-bit UUID | Properties | Permissions | Direction | Payload |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Primary Service** | `7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A01` | Primary | — | — | Container |
| `CONTROL_CMD` | `7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A02` | `WRITE` | `WRITE_ENCRYPTED_MITM` | Mac → Phone | TLV command frames |
| `CONTROL_EVENT` | `7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A03` | `READ`, `NOTIFY` | `READ_ENCRYPTED_MITM` | Phone → Mac | TLV status/event frames |
| `SYNC_TX` | `7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A04` | `NOTIFY` | `READ_ENCRYPTED_MITM` | Phone → Mac | Chunked UTF-8 / binary frames |
| `SYNC_RX` | `7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A05` | `WRITE_NO_RESPONSE`, `WRITE` | `WRITE_ENCRYPTED_MITM` | Mac → Phone | Chunked UTF-8 / binary frames |
| **CCCD** (Standard) | `00002902-0000-1000-8000-00805F9B34FB` | Read / Write | `READ/WRITE_ENCRYPTED_MITM` | Bidirectional | Client notification enable |

### UUID Suffix Convention
Base UUID: `7A3F0001-9B4E-4C2A-8D11-5E6F7C8Bxxxx`
- `0x9A01`: Primary Service
- `0x9A02`: `CONTROL_CMD`
- `0x9A03`: `CONTROL_EVENT`
- `0x9A04`: `SYNC_TX`
- `0x9A05`: `SYNC_RX`

---

## 3. Packet Framing & MTU-Safe Chunking

Every write/notification on **all four characteristics** uses the canonical **6-byte header**:

```text
 0       1       2       3       4       5       6 .. N
+-------+-------+-------+-------+-------+-------+--------------------+
|  ver  | type  |  msg_id (BE)  |  idx  | total |  payload (0..M B)  |
+-------+-------+-------+-------+-------+-------+--------------------+
```

| Field | Size | Encoding | Notes |
| :--- | :--- | :--- | :--- |
| `version` | 1 byte | `uint8` | Protocol version. Currently `0x01`. |
| `msg_type` | 1 byte | `uint8` | See Message Type Registry below. |
| `msg_id` | 2 bytes | `uint16` big-endian | Monotonic wrapping ID per sender; groups chunks. |
| `chunk_idx` | 1 byte | `uint8` | Zero-based index (`0 <= chunk_idx < total_chunks`). |
| `total_chunks` | 1 byte | `uint8` | Total chunk count (`1..255`). |
| `payload` | `0..M` | bytes | Slice of the logical message payload. |

### MTU & Chunk Size Calculation
- Target negotiated ATT MTU: **512 bytes** (fallback **185 bytes**, minimum safe default **23 bytes**).
- ATT notification/write overhead: **3 bytes** (`ATT_OP` + `handle`).
- Effective GATT value size: `effective_mtu = negotiated_mtu - 3`.
- Max payload per chunk: `max_chunk_payload = max(1, effective_mtu - 6)`.
  - At MTU 512: `512 - 3 - 6 = 503` bytes per chunk.
  - At MTU 185: `185 - 3 - 6 = 176` bytes per chunk.
  - At MTU 23: `23 - 3 - 6 = 14` bytes per chunk.
- **Reassembly rules:**
  - Buffer chunks keyed by `(sender_role, msg_id)`.
  - Reject chunks with `version != 0x01`, `total_chunks == 0`, or `chunk_idx >= total_chunks`.
  - Reject duplicate/conflicting `total_chunks` for the same in-flight `msg_id`.
  - Reassembly timeout: **5,000 ms** since the first chunk of `msg_id` arrived; incomplete buffers are evicted to bound memory.
  - Max single BLE logical payload: **4,096 bytes (4 KB)**. Larger payloads MUST escalate via `LAN_HANDOFF_REQ`.

---

## 4. Message Type Registry (`msg_type`)

### Control Plane (`CONTROL_CMD` / `CONTROL_EVENT`)
| Code | Name | Characteristic | Payload Format |
| :--- | :--- | :--- | :--- |
| `0x01` | `CMD_HOTSPOT_ON` | `CONTROL_CMD` | TLV (optional `TLV_TIMEOUT_MS`) |
| `0x02` | `CMD_HOTSPOT_OFF` | `CONTROL_CMD` | Empty or TLV |
| `0x03` | `CMD_REQUEST_STATUS` | `CONTROL_CMD` | Empty |
| `0x04` | `CMD_START_LAN_SERVER` | `CONTROL_CMD` | TLV (`TLV_CONTENT_TYPE`, `TLV_BYTE_SIZE`) |
| `0x05` | `CMD_PING` | `CONTROL_CMD` | TLV (`TLV_TIMESTAMP_MS`) |
| `0x10` | `EVT_STATUS` | `CONTROL_EVENT` | TLV (hotspot state, battery, RSSI, Shizuku health, device name) |
| `0x11` | `EVT_HOTSPOT_READY` | `CONTROL_EVENT` | TLV (`TLV_SSID`, `TLV_PASSPHRASE`, `TLV_HOTSPOT_STATE`) |
| `0x12` | `EVT_HOTSPOT_STOPPED` | `CONTROL_EVENT` | TLV (`TLV_HOTSPOT_STATE`) |
| `0x13` | `EVT_HOTSPOT_ERROR` | `CONTROL_EVENT` | TLV (`TLV_ERROR_CODE`, `TLV_ERROR_MSG`) |
| `0x14` | `EVT_PONG` | `CONTROL_EVENT` | TLV (`TLV_TIMESTAMP_MS`, `TLV_BATTERY_PCT`) |

### Sync & Data Plane (`SYNC_TX` / `SYNC_RX`)
| Code | Name | Characteristic | Payload Format |
| :--- | :--- | :--- | :--- |
| `0x20` | `CLIPBOARD_TEXT` | `SYNC_TX` / `SYNC_RX` | TLV (`TLV_SOURCE_ID`, `TLV_SHA256`, `TLV_TEXT`, `TLV_TIMESTAMP_MS`) |
| `0x21` | `OTP_EVENT` | `SYNC_TX` | TLV (`TLV_SOURCE_ID`, `TLV_SHA256`, `TLV_OTP_CODE`, `TLV_OTP_SENDER`, `TLV_TIMESTAMP_MS`) |
| `0x22` | `HANDOFF_URL` | `SYNC_TX` / `SYNC_RX` | TLV (`TLV_SOURCE_ID`, `TLV_SHA256`, `TLV_TEXT`) |
| `0x30` | `LAN_HANDOFF_REQ` | `SYNC_TX` / `CONTROL_EVENT` | TLV (`TLV_LAN_IP`, `TLV_LAN_PORT`, `TLV_TLS_FINGERPRINT`, `TLV_ONE_TIME_TOKEN`, `TLV_CONTENT_TYPE`, `TLV_BYTE_SIZE`, `TLV_FILE_NAME`, `TLV_SHA256`) |
| `0x31` | `LAN_HANDOFF_DONE` | `SYNC_RX` / `CONTROL_CMD` | TLV (`TLV_ONE_TIME_TOKEN`, `TLV_STATUS_OK`) |

---

## 5. Binary TLV Encoding

Each logical payload is a sequence of zero or more TLV entries:

```text
+----------+-----------------+----------------------+
| tag (1B) | len (2B BE)     | value (len bytes)    |
+----------+-----------------+----------------------+
```

- `tag`: `uint8`
- `length`: `uint16` big-endian (`0..65535`)
- Integers are encoded big-endian (`uint8`, `uint32`, `int32`, `uint64`).
- Strings are UTF-8 without null termination.

### Tag Registry
| Tag | Name | Type | Description |
| :--- | :--- | :--- | :--- |
| `0x01` | `TLV_HOTSPOT_STATE` | `uint8` | `0=OFF`, `1=STARTING`, `2=ACTIVE`, `3=STOPPING`, `4=ERROR` |
| `0x02` | `TLV_SSID` | UTF-8 | SoftAP network SSID |
| `0x03` | `TLV_PASSPHRASE` | UTF-8 | SoftAP WPA2/WPA3 passphrase |
| `0x04` | `TLV_BATTERY_PCT` | `uint8` | Battery percentage (`0..100`) |
| `0x05` | `TLV_RSSI_DBM` | `int8` | Signal strength in dBm (e.g., `-58`) |
| `0x06` | `TLV_SHIZUKU_OK` | `uint8` | `0=UNAVAILABLE`, `1=READY`, `2=PERMISSION_NEEDED` |
| `0x07` | `TLV_APPLE_IE_OK` | `uint8` | `0=OFF`, `1=ACTIVE` |
| `0x08` | `TLV_TIMEOUT_MS` | `uint64` | Hotspot auto-shutdown timeout (default `180000`) |
| `0x09` | `TLV_ERROR_CODE` | `uint8` | `1=SHIZUKU_DOWN`, `2=TETHER_FAILED`, `3=VENDOR_IE_FAILED`, `4=AUTH_REJECTED`, `5=LAN_FAILED` |
| `0x0A` | `TLV_ERROR_MSG` | UTF-8 | Human-readable diagnostic |
| `0x0B` | `TLV_DEVICE_NAME` | UTF-8 | Display name of peer |
| `0x10` | `TLV_SOURCE_ID` | UTF-8 | Stable per-device UUID/ID for echo suppression |
| `0x11` | `TLV_SHA256` | `32B` | Raw SHA-256 digest of content (UTF-8 bytes or file bytes) |
| `0x12` | `TLV_TEXT` | UTF-8 | Clipboard text or Handoff URL |
| `0x13` | `TLV_TIMESTAMP_MS` | `uint64` | Unix epoch milliseconds |
| `0x14` | `TLV_OTP_CODE` | UTF-8 | Extracted 4–8 digit OTP code |
| `0x15` | `TLV_OTP_SENDER` | UTF-8 | App/sender label for notification banner |
| `0x20` | `TLV_LAN_IP` | UTF-8 | Local IPv4/IPv6 address of ephemeral server |
| `0x21` | `TLV_LAN_PORT` | `uint16` | Listening TCP port |
| `0x22` | `TLV_TLS_FINGERPRINT` | `32B` | SHA-256 fingerprint of ephemeral self-signed X.509 cert |
| `0x23` | `TLV_ONE_TIME_TOKEN` | UTF-8 | CSPRNG hex token (32 bytes = 64 hex chars), invalidated after 1 use |
| `0x24` | `TLV_CONTENT_TYPE` | UTF-8 | MIME type (e.g., `image/png`, `application/octet-stream`) |
| `0x25` | `TLV_BYTE_SIZE` | `uint64` | Exact payload length in bytes |
| `0x26` | `TLV_FILE_NAME` | UTF-8 | Original filename |
| `0x27` | `TLV_STATUS_OK` | `uint8` | `1=OK`, `0=FAILED` |
| `0x28` | `TLV_IS_CHARGING` | `uint8` | `1=CHARGING`, `0=BATTERY` |

---

## 6. Apple 802.11 Personal Hotspot Vendor Specific IE

To make macOS display the native chain-link Personal Hotspot icon, enforce Low Data / metered mode, and apply hotspot auto-join policies:

- **Element ID:** `221` (`0xDD`)
- **Element ID Extension:** `0`
- **Length:** `10` bytes
- **Payload (hex):** `00 17 F2 06 01 01 03 01 00 00`
  - `00 17 F2` — Apple OUI
  - `06` — Hotspot sub-type
  - `01 01` — Version 1
  - `03 01 00 00` — Flags (cellular/tethered capabilities)
- **Android API:** `SoftApConfiguration.Builder#setVendorElements(List<ScanResult.InformationElement>)` via Shizuku `UserService` (UID 2000).
- **Default Auto-Shutdown Timeout:** `180_000` ms (3 minutes) with `setAutoShutdownEnabled(true)`.

---

## 7. Security & Echo-Loop Prevention

1. **Link-layer encryption:** Android rejects any GATT read/write from a device whose `bondState != BluetoothDevice.BOND_BONDED`.
2. **Pairing secret (32 bytes):** Generated with CSPRNG during initial QR setup (`continuitybridge://pair?id=<deviceId>&name=<name>&secret=<base64url>`). Used for optional app-layer AES-256-GCM framing over LAN transfers:
   - Wire format: `[nonce:12B][ciphertext + tag(16B)]`.
   - AAD: UTF-8 `one_time_token`.
3. **Ephemeral LAN TLS:**
   - Bound strictly to the local hotspot/LAN interface with an ephemeral self-signed X.509 certificate.
   - SHA-256 certificate fingerprint is pinned via `LAN_HANDOFF_REQ` over the encrypted BLE channel.
   - Requires `X-Continuity-Token: <one_time_token>` header; returns `403` otherwise.
   - Immediately shuts down on `LAN_HANDOFF_DONE`, successful single GET, or 30-second idle timeout.
4. **Clipboard / OTP Loop Prevention:**
   - Every `CLIPBOARD_TEXT` and `OTP_EVENT` carries `TLV_SOURCE_ID` and `TLV_SHA256`.
   - Receivers record `(sha256, expiry = now + 5_000ms)` **before** writing to the local system clipboard/pasteboard.
   - Outgoing listeners ignore events whose `sha256` is still in the 5-second dedupe cache or whose `source_device_id` matches the local device ID.
