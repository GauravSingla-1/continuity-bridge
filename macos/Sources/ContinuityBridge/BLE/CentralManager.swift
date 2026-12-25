@preconcurrency import CoreBluetooth
import ContinuityBridgeCore
import Foundation

/// Event-driven CBCentralManager with saved-peripheral auto-reconnection and exponential reconnect backoff.
public final class CentralManager: NSObject, @unchecked Sendable {
    public enum LinkEvent: Sendable {
        case bluetoothState(CBManagerState)
        case scanning
        case connected(name: String, identifier: UUID)
        case disconnected
        case sessionEvent(PeripheralSession.Event)
    }

    private let onEvent: @Sendable (LinkEvent) -> Void
    private let queue = DispatchQueue(label: "dev.continuitybridge.ble.central")
    private var central: CBCentralManager!
    private var session: PeripheralSession?
    private var targetPeripheral: CBPeripheral?
    private var reconnectAttempt = 0
    private var reconnectWorkItem: DispatchWorkItem?
    private let savedPeripheralKey = "dev.continuitybridge.last_peripheral_uuid"

    public init(onEvent: @escaping @Sendable (LinkEvent) -> Void) {
        self.onEvent = onEvent
        super.init()
        var options: [String: Any] = [
            CBCentralManagerOptionShowPowerAlertKey: false
        ]
        #if os(iOS)
        options[CBCentralManagerOptionRestoreIdentifierKey] = "dev.continuitybridge.central.restore"
        #endif
        self.central = CBCentralManager(delegate: self, queue: queue, options: options)
    }

    public func startScanning() {
        queue.async { [weak self] in
            guard let self else { return }
            guard self.central.state == .poweredOn else { return }
            let serviceUUID = CBUUID(string: ProtocolConstants.serviceUUIDString)

            // 1. Reattach if system already holds a BLE connection
            let alreadyConnected = self.central.retrieveConnectedPeripherals(withServices: [serviceUUID])
            if let existing = alreadyConnected.first {
                if existing.state == .connected, let currentSession = self.session, currentSession.peripheral.identifier == existing.identifier {
                    currentSession.rediscoverServices()
                    return
                }
                self.connect(to: existing)
                return
            }

            // 2. Restore previously bonded peripheral UUID on macOS across relaunches
            if let uuidStr = UserDefaults.standard.string(forKey: self.savedPeripheralKey),
               let uuid = UUID(uuidString: uuidStr),
               let known = self.central.retrievePeripherals(withIdentifiers: [uuid]).first {
                self.connect(to: known)
            }

            self.central.scanForPeripherals(
                withServices: [serviceUUID],
                options: [CBCentralManagerScanOptionAllowDuplicatesKey: false]
            )
            self.onEvent(.scanning)
        }
    }

    @discardableResult
    public func sendControlCommand(
        msgType: ProtocolConstants.MsgType,
        payload: Data = Data(),
        queueIfRediscovering: Bool = true
    ) -> Bool {
        queue.sync {
            guard let session = self.session else { return false }
            return session.sendControlCommand(
                msgType: msgType,
                payload: payload,
                queueIfRediscovering: queueIfRediscovering
            )
        }
    }

    @discardableResult
    public func sendSyncPayload(
        msgType: ProtocolConstants.MsgType,
        payload: Data,
        queueIfRediscovering: Bool = true
    ) -> Bool {
        queue.sync {
            guard let session = self.session else { return false }
            return session.sendSyncPayload(
                msgType: msgType,
                payload: payload,
                queueIfRediscovering: queueIfRediscovering
            )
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
        let attempt = reconnectAttempt
        let item = DispatchWorkItem { [weak self] in
            guard let self else { return }
            guard self.central.state == .poweredOn else { return }
            // Attempt direct connect on first retry; also scan on retries >= 2 so rotated BLE RPAs recover automatically.
            if attempt == 1, let peripheral = self.targetPeripheral {
                self.connect(to: peripheral)
            } else {
                self.targetPeripheral = nil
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
        } else {
            reconnectWorkItem?.cancel()
            session = nil
            onEvent(.disconnected)
        }
    }

    #if os(iOS)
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
    #endif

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
        UserDefaults.standard.set(peripheral.identifier.uuidString, forKey: savedPeripheralKey)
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
