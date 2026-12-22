import SwiftUI

@main
struct ContinuityBridgeApp: App {
    @StateObject private var coordinator = BridgeCoordinator()

    var body: some Scene {
        MenuBarExtra {
            MenuBarView(coordinator: coordinator)
        } label: {
            Image(systemName: coordinator.isConnected ? "personalhotspot" : "link.badge.plus")
        }
        .menuBarExtraStyle(.window)
    }
}
