@preconcurrency import CoreBluetooth
import ContinuityBridgeCore
import Foundation
import os

/// Manages a single connected Android peripheral session, discovering the ContinuityBridge GATT service,
/// subscribing to encrypted notifications (handling post-bonding CCCD retries), and performing MTU-safe chunked TX/RX.
public final class PeripheralSession: NSObject, @unchecked Sendable {
    public enum Event: Sendable {
        case ready(mtu: Int)
        case rssiUpdated(Int)
        case controlEvent(ReassembledMessage)
        case syncMessage(ReassembledMessage)
        case writeFailed(isControl: Bool, msgType: ProtocolConstants.MsgType, payload: Data)
    }

    public let peripheral: CBPeripheral
    private let logger = Logger(subsystem: "dev.continuitybridge.macos", category: "PeripheralSession")
    private let onEvent: @Sendable (Event) -> Void
    private let controlChunker = PacketChunker()
    private let syncChunker = PacketChunker()

    private var controlCmdChar: CBCharacteristic?
    private var controlEventChar: CBCharacteristic?
    private var syncTxChar: CBCharacteristic?
    private var syncRxChar: CBCharacteristic?
    private var notifiedReady = false
    private var subscribeRetries = 0
    private var lastControlWrite: (ProtocolConstants.MsgType, Data)?
    private var lastSyncWrite: (ProtocolConstants.MsgType, Data)?
    private var pendingControlQueue: [(ProtocolConstants.MsgType, Data)] = []
    private var pendingSyncQueue: [(ProtocolConstants.MsgType, Data)] = []
    private var isRediscovering = false

    public var hasControlChannel: Bool { controlCmdChar != nil }
    public var hasSyncChannel: Bool { syncRxChar != nil }
    public var isConnectedOrRecovering: Bool { peripheral.state == .connected && (controlCmdChar != nil || isRediscovering) }

    public init(peripheral: CBPeripheral, onEvent: @escaping @Sendable (Event) -> Void) {
        self.peripheral = peripheral
        self.onEvent = onEvent
        super.init()
        peripheral.delegate = self
    }

    public func discoverServices() {
        peripheral.discoverServices([CBUUID(string: ProtocolConstants.serviceUUIDString)])
    }

    /// Re-discovers GATT handles and re-subscribes CCCDs (called on GATT Service Changed or write failure).
    public func rediscoverServices() {
        logger.info("Re-discovering BLE GATT services & CCCD handles")
        isRediscovering = true
        controlCmdChar = nil
        controlEventChar = nil
        syncTxChar = nil
        syncRxChar = nil
        notifiedReady = false
        subscribeRetries = 0
        controlChunker.clear()
        syncChunker.clear()
        discoverServices()
    }

    @discardableResult
    public func sendControlCommand(
        msgType: ProtocolConstants.MsgType,
        payload: Data = Data(),
        queueIfRediscovering: Bool = true
    ) -> Bool {
        guard let char = controlCmdChar else {
            if queueIfRediscovering && isRediscovering && peripheral.state == .connected {
                if pendingControlQueue.count < 8 {
                    pendingControlQueue.append((msgType, payload))
                }
                return true
            }
            return false
        }
        let mtu = negotiatedMTU()
        guard let frames = try? controlChunker.chunk(msgType: msgType.rawValue, payload: payload, negotiatedMTU: mtu) else {
            return false
        }
        lastControlWrite = (msgType, payload)
        for frame in frames {
            peripheral.writeValue(frame, for: char, type: .withResponse)
        }
        return true
    }

    @discardableResult
    public func sendSyncPayload(
        msgType: ProtocolConstants.MsgType,
        payload: Data,
        queueIfRediscovering: Bool = true
    ) -> Bool {
        guard let char = syncRxChar else {
            if queueIfRediscovering && isRediscovering && peripheral.state == .connected {
                if pendingSyncQueue.count < 8 {
                    pendingSyncQueue.append((msgType, payload))
                }
                return true
            }
            return false
        }
        let mtu = negotiatedMTU()
        guard let frames = try? syncChunker.chunk(msgType: msgType.rawValue, payload: payload, negotiatedMTU: mtu) else {
            return false
        }
        lastSyncWrite = (msgType, payload)
        // Prefer .withResponse when supported so stale GATT handles are immediately detected & healed.
        let writeType: CBCharacteristicWriteType = char.properties.contains(.write) ? .withResponse : .withoutResponse
        for frame in frames {
            peripheral.writeValue(frame, for: char, type: writeType)
        }
        return true
    }

    public func requestRssiRead() {
        peripheral.readRSSI()
    }

    public func negotiatedMTU() -> Int {
        let maxWrite = peripheral.maximumWriteValueLength(for: .withoutResponse)
        return max(ProtocolConstants.minMTU, min(ProtocolConstants.targetMTU, maxWrite + ProtocolConstants.attOverheadBytes))
    }

    private func sendHelloStatusRequest() {
        let macName = Host.current().localizedName ?? "Mac"
        var enc = TlvCodec.Encoder()
        enc.putString(.deviceName, macName)
        sendControlCommand(msgType: .cmdRequestStatus, payload: enc.build())
    }
}

extension PeripheralSession: CBPeripheralDelegate {
    public func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard error == nil, let services = peripheral.services else { return }
        let charUUIDs = [
            CBUUID(string: ProtocolConstants.controlCmdUUIDString),
            CBUUID(string: ProtocolConstants.controlEventUUIDString),
            CBUUID(string: ProtocolConstants.syncTxUUIDString),
            CBUUID(string: ProtocolConstants.syncRxUUIDString)
        ]
        for service in services where service.uuid == CBUUID(string: ProtocolConstants.serviceUUIDString) {
            peripheral.discoverCharacteristics(charUUIDs, for: service)
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard error == nil, let chars = service.characteristics else { return }
        for char in chars {
            switch char.uuid.uuidString.uppercased() {
            case ProtocolConstants.controlCmdUUIDString:
                controlCmdChar = char
            case ProtocolConstants.controlEventUUIDString:
                controlEventChar = char
                peripheral.setNotifyValue(true, for: char)
            case ProtocolConstants.syncTxUUIDString:
                syncTxChar = char
                peripheral.setNotifyValue(true, for: char)
            case ProtocolConstants.syncRxUUIDString:
                syncRxChar = char
            default:
                break
            }
        }
        isRediscovering = false
        if controlCmdChar != nil && !pendingControlQueue.isEmpty {
            let queued = pendingControlQueue
            pendingControlQueue.removeAll()
            for item in queued {
                _ = sendControlCommand(msgType: item.0, payload: item.1)
            }
        }
        if syncRxChar != nil && !pendingSyncQueue.isEmpty {
            let queued = pendingSyncQueue
            pendingSyncQueue.removeAll()
            for item in queued {
                _ = sendSyncPayload(msgType: item.0, payload: item.1)
            }
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: Error?) {
        if let _ = error {
            // Pairing / MITM encryption may still be completing — retry subscription cleanly
            guard subscribeRetries < 5 else { return }
            subscribeRetries += 1
            DispatchQueue.global(qos: .utility).asyncAfter(deadline: .now() + 1.5) { [weak self] in
                guard let self, self.peripheral.state == .connected else { return }
                self.peripheral.setNotifyValue(true, for: characteristic)
            }
            return
        }

        if characteristic.uuid.uuidString.uppercased() == ProtocolConstants.controlEventUUIDString,
           characteristic.isNotifying {
            if !notifiedReady {
                notifiedReady = true
                onEvent(.ready(mtu: negotiatedMTU()))
            }
            sendHelloStatusRequest()
            peripheral.readRSSI()
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard error == nil, let data = characteristic.value else { return }
        switch characteristic.uuid.uuidString.uppercased() {
        case ProtocolConstants.controlEventUUIDString:
            if let message = controlChunker.onFrameReceived(data) {
                onEvent(.controlEvent(message))
            }
        case ProtocolConstants.syncTxUUIDString:
            if let message = syncChunker.onFrameReceived(data) {
                onEvent(.syncMessage(message))
            }
        default:
            break
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didReadRSSI RSSI: NSNumber, error: Error?) {
        if error == nil {
            onEvent(.rssiUpdated(RSSI.intValue))
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didModifyServices invalidatedServices: [CBService]) {
        // Samsung OneUI's mcfserver dynamically registers/unregisters GATT services whenever Mobile Hotspot
        // starts or stops, triggering GATT Service Changed (0x2A05) on macOS CoreBluetooth.
        // Immediately refresh our handles and CCCD subscriptions so BLE never stalls across Hotspot toggles!
        logger.info("GATT didModifyServices (\(invalidatedServices.count) invalidated) -> refreshing handles")
        rediscoverServices()
    }

    public func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        let uuid = characteristic.uuid.uuidString.uppercased()
        guard let error else {
            // Clear stale write cache on successful ACK so a later error never replays an old command.
            if uuid == ProtocolConstants.controlCmdUUIDString {
                lastControlWrite = nil
            } else if uuid == ProtocolConstants.syncRxUUIDString {
                lastSyncWrite = nil
            }
            return
        }
        logger.warning("BLE write error on \(characteristic.uuid.uuidString, privacy: .public): \(error.localizedDescription, privacy: .public)")
        // Let BridgeCoordinator own single-path failover (Wi-Fi if available, else re-queue on BLE once)
        // and coalesce rediscoverServices so N failed chunks never trigger N rediscoveries or double-delivery.
        if !isRediscovering {
            rediscoverServices()
        }
        if uuid == ProtocolConstants.controlCmdUUIDString, let pending = lastControlWrite {
            lastControlWrite = nil
            onEvent(.writeFailed(isControl: true, msgType: pending.0, payload: pending.1))
        } else if uuid == ProtocolConstants.syncRxUUIDString, let pending = lastSyncWrite {
            lastSyncWrite = nil
            onEvent(.writeFailed(isControl: false, msgType: pending.0, payload: pending.1))
        }
    }
}
