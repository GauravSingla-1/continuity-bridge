import Foundation
import IOKit.ps

/// Event-driven macOS battery & charging monitor using IOKit Power Sources (zero polling, zero permissions).
public final class MacBatteryMonitor: @unchecked Sendable {
    public struct Snapshot: Equatable, Sendable {
        public let percentage: Int?
        public let isCharging: Bool
        public let deviceName: String

        public init(percentage: Int?, isCharging: Bool, deviceName: String) {
            self.percentage = percentage
            self.isCharging = isCharging
            self.deviceName = deviceName
        }
    }

    private let onUpdate: @Sendable (Snapshot) -> Void
    private let lock = NSLock()
    private var runLoopSource: CFRunLoopSource?
    private var lastSnapshot: Snapshot?
    private let cachedName: String

    public init(onUpdate: @escaping @Sendable (Snapshot) -> Void) {
        self.onUpdate = onUpdate
        let raw = Host.current().localizedName?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.cachedName = (raw?.isEmpty == false ? raw! : "MacBook")
    }

    public func currentSnapshot() -> Snapshot {
        guard let blob = IOPSCopyPowerSourcesInfo()?.takeRetainedValue(),
              let list = IOPSCopyPowerSourcesList(blob)?.takeRetainedValue() as? [CFTypeRef] else {
            return Snapshot(percentage: nil, isCharging: false, deviceName: cachedName)
        }

        for ps in list {
            guard let desc = IOPSGetPowerSourceDescription(blob, ps)?.takeUnretainedValue() as? [String: Any] else {
                continue
            }
            if let type = desc[kIOPSTypeKey] as? String, type == kIOPSInternalBatteryType {
                let current = desc[kIOPSCurrentCapacityKey] as? Int
                let maxCap = desc[kIOPSMaxCapacityKey] as? Int
                let pct: Int?
                if let cur = current, let maxVal = maxCap, maxVal > 0 {
                    pct = min(max((cur * 100) / maxVal, 0), 100)
                } else {
                    pct = nil
                }
                let isCharging = (desc[kIOPSIsChargingKey] as? Bool) ?? false
                let powerSource = desc[kIOPSPowerSourceStateKey] as? String
                let onAC = powerSource == kIOPSACPowerValue
                let isCharged = (desc[kIOPSIsChargedKey] as? Bool) ?? false
                return Snapshot(
                    percentage: pct,
                    isCharging: isCharging || (onAC && isCharged),
                    deviceName: cachedName
                )
            }
        }
        return Snapshot(percentage: nil, isCharging: false, deviceName: cachedName)
    }

    public func start() {
        let initial = currentSnapshot()
        emitIfChanged(initial, force: true)

        let context = Unmanaged.passUnretained(self).toOpaque()
        if let source = IOPSNotificationCreateRunLoopSource({ ctx in
            guard let ctx else { return }
            let monitor = Unmanaged<MacBatteryMonitor>.fromOpaque(ctx).takeUnretainedValue()
            monitor.emitIfChanged(monitor.currentSnapshot(), force: false)
        }, context)?.takeRetainedValue() {
            lock.withLock {
                self.runLoopSource = source
            }
            CFRunLoopAddSource(CFRunLoopGetMain(), source, .commonModes)
        }
    }

    public func stop() {
        let src: CFRunLoopSource? = lock.withLock {
            let s = runLoopSource
            runLoopSource = nil
            return s
        }
        if let src {
            CFRunLoopRemoveSource(CFRunLoopGetMain(), src, .commonModes)
        }
    }

    private func emitIfChanged(_ snapshot: Snapshot, force: Bool) {
        let shouldEmit: Bool = lock.withLock {
            if !force, lastSnapshot == snapshot { return false }
            lastSnapshot = snapshot
            return true
        }
        if shouldEmit {
            onUpdate(snapshot)
        }
    }
}
