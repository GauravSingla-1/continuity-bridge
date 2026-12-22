@preconcurrency import CoreBluetooth
import ContinuityBridgeCore
import Foundation

/// Manages a single connected Android peripheral session, discovering the ContinuityBridge GATT service,
/// subscribing to encrypted notifications, and performing MTU-safe chunked TX/RX.
public final class PeripheralSession: NSObject, @unchecked Sendable {
    public enum Event: Sendable {
        case ready(mtu: Int)
        case rssiUpdated(Int)
        case controlEvent(ReassembledMessage)
        case syncMessage(ReassembledMessage)
    }

    public let peripheral: CBPeripheral
    private let onEvent: @Sendable (Event) -> Void
    private let controlChunker = PacketChunker()
    private let syncChunker = PacketChunker()

    private var controlCmdChar: CBCharacteristic?
    private var controlEventChar: CBCharacteristic?
    private var syncTxChar: CBCharacteristic?
    private var syncRxChar: CBCharacteristic?

    public init(peripheral: CBPeripheral, onEvent: @escaping @Sendable (Event) -> Void) {
        self.peripheral = peripheral
        self.onEvent = onEvent
        super.init()
        peripheral.delegate = self
    }

    public func discoverServices() {
        peripheral.discoverServices([CBUUID(string: ProtocolConstants.serviceUUIDString)])
    }

    public func sendControlCommand(msgType: ProtocolConstants.MsgType, payload: Data = Data()) {
        guard let char = controlCmdChar else { return }
        let mtu = negotiatedMTU()
        guard let frames = try? controlChunker.chunk(msgType: msgType.rawValue, payload: payload, negotiatedMTU: mtu) else {
            return
        }
        for frame in frames {
            peripheral.writeValue(frame, for: char, type: .withResponse)
        }
    }

    public func sendSyncPayload(msgType: ProtocolConstants.MsgType, payload: Data) {
        guard let char = syncRxChar else { return }
        let mtu = negotiatedMTU()
        guard let frames = try? syncChunker.chunk(msgType: msgType.rawValue, payload: payload, negotiatedMTU: mtu) else {
            return
        }
        let writeType: CBCharacteristicWriteType = char.properties.contains(.writeWithoutResponse) ? .withoutResponse : .withResponse
        for frame in frames {
            peripheral.writeValue(frame, for: char, type: writeType)
        }
    }

    public func requestRssiRead() {
        peripheral.readRSSI()
    }

    public func negotiatedMTU() -> Int {
        let maxWrite = peripheral.maximumWriteValueLength(for: .withoutResponse)
        return max(ProtocolConstants.minMTU, min(ProtocolConstants.targetMTU, maxWrite + ProtocolConstants.attOverheadBytes))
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
        if controlCmdChar != nil && controlEventChar != nil {
            onEvent(.ready(mtu: negotiatedMTU()))
            sendControlCommand(msgType: .cmdRequestStatus)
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
}
