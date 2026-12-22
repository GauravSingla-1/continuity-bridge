import CoreBluetooth
import ContinuityBridgeCore
import Foundation

/// Event-driven CBCentralManager with state restoration and exponential reconnect backoff.
public final class CentralManager: NSObject, @unchecked Sendable {
    public enum LinkEvent: Sendable {
        case bluetoothState(CBManagerState)
        case scanning
        case connected(name: String, identifier: UUID)
        case disconnected
        case sessionEvent(PeripheralSession.Event)
    }

    private let onEvent: (LinkEvent) -> Void
    private let queue = DispatchQueue(label: "dev.continuitybridge.ble.central")
    private var central: CBCentralManager!
    private var session: PeripheralSession?
    private var targetPeripheral: CBPeripheral?
    private var reconnectAttempt = 0
    private var reconnectWorkItem: DispatchWorkItem?

    public init(onEvent: @escaping (LinkEvent) -> Void) {
        self.onEvent = onEvent
        super.init()
        self.central = CBCentralManager(
            delegate: self,
            queue: queue,
            options: [
                CBCentralManagerOptionRestoreIdentifierKey: "dev.continuitybridge.central.restore",
                CBCentralManagerOptionShowPowerAlertKey: true
            ]
        )
    }

    public func startScanning() {
        queue.async { [weak self] in
            guard let self else { return }
            guard self.central.state == .poweredOn else { return }
            let serviceUUID = CBUUID(string: ProtocolConstants.serviceUUIDString)
            let alreadyConnected = self.central.retrieveConnectedPeripherals(withServices: [serviceUUID])
            if let existing = alreadyConnected.first {
                self.connect(to: existing)
                return
            }
            self.central.scanForPeripherals(
                withServices: [serviceUUID],
                options: [CBCentralManagerScanOptionAllowDuplicatesKey: false]
            )
            self.onEvent(.scanning)
        }
    }

    public func sendControlCommand(msgType: ProtocolConstants.MsgType, payload: Data = Data()) {
        queue.async { [weak self] in
            self?.session?.sendControlCommand(msgType: msgType, payload: payload)
        }
    }

    public func sendSyncPayload(msgType: ProtocolConstants.MsgType, payload: Data) {
        queue.async { [weak self] in
            self?.session?.sendSyncPayload(msgType: msgType, payload: payload)
        }
    }

    private func connect(to peripheral: CBPeripheral) {
        targetPeripheral = peripheral
        central.stopScan()
        central.connect(peripheral, options: [
            CBConnectPeripheralOptionNotifyOnDisconnectionKey: true
        ])
    }

    private func scheduleReconnect() {
        reconnectWorkItem?.cancel()
        reconnectAttempt = min(reconnectAttempt + 1, 6)
        let delay = min(30.0, pow(2.0, Double(reconnectAttempt)))
        let item = DispatchWorkItem { [weak self] in
            guard let self else { return }
            if let peripheral = self.targetPeripheral {
                self.connect(to: peripheral)
            } else {
                self.startScanning()
            }
        }
        reconnectWorkItem = item
        queue.asyncAfter(deadline: .now() + delay, execute: item)
    }
}

extension CentralManager: CBCentralManagerDelegate {
    public func centralManagerDidUpdateState(_ central: CBCentralManager) {
        onEvent(.bluetoothState(central.state))
        if central.state == .poweredOn {
            startScanning()
        }
    }

    public func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        if let peripherals = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral],
           let restored = peripherals.first {
            targetPeripheral = restored
            if restored.state == .connected {
                let s = PeripheralSession(peripheral: restored) { [weak self] ev in
                    self?.onEvent(.sessionEvent(ev))
                }
                session = s
                s.discoverServices()
            }
        }
    }

    public func centralManager(
        _ central: CBCentralManager,
        didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi RSSI: NSNumber
    ) {
        connect(to: peripheral)
    }

    public func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        reconnectAttempt = 0
        reconnectWorkItem?.cancel()
        let name = peripheral.name ?? "Android Phone"
        onEvent(.connected(name: name, identifier: peripheral.identifier))
        let newSession = PeripheralSession(peripheral: peripheral) { [weak self] ev in
            self?.onEvent(.sessionEvent(ev))
        }
        session = newSession
        newSession.discoverServices()
    }

    public func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        session = nil
        onEvent(.disconnected)
        scheduleReconnect()
    }

    public func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        onEvent(.disconnected)
        scheduleReconnect()
    }
}
