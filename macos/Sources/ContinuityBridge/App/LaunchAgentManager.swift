import Foundation
import ServiceManagement

/// Registers ContinuityBridge to start automatically at login via `SMAppService.mainApp`.
public final class LaunchAgentManager: @unchecked Sendable {
    public init() {}

    public var isEnabled: Bool {
        SMAppService.mainApp.status == .enabled
    }

    public func setEnabled(_ enabled: Bool) throws {
        if enabled {
            try SMAppService.mainApp.register()
        } else {
            try SMAppService.mainApp.unregister()
        }
    }
}
