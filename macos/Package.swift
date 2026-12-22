// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "ContinuityBridge",
    platforms: [
        .macOS(.v14)
    ],
    products: [
        .library(name: "ContinuityBridgeCore", targets: ["ContinuityBridgeCore"]),
        .executable(name: "ContinuityBridge", targets: ["ContinuityBridge"]),
        .executable(name: "continuity-bridge", targets: ["continuity-bridge-cli"])
    ],
    targets: [
        .target(
            name: "ContinuityBridgeCore",
            path: "Sources/ContinuityBridgeCore"
        ),
        .executableTarget(
            name: "ContinuityBridge",
            dependencies: ["ContinuityBridgeCore"],
            path: "Sources/ContinuityBridge"
        ),
        .executableTarget(
            name: "continuity-bridge-cli",
            dependencies: ["ContinuityBridgeCore"],
            path: "Sources/continuity-bridge-cli"
        ),
        .testTarget(
            name: "ContinuityBridgeCoreTests",
            dependencies: ["ContinuityBridgeCore"],
            path: "Tests/ContinuityBridgeCoreTests"
        )
    ]
)
