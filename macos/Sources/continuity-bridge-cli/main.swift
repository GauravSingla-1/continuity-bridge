import ContinuityBridgeCore
import Darwin
import Foundation

/// Lightweight CLI for scripts & SketchyBar status hooks.
/// Usage:
///   continuity-bridge hotspot on|off|status
///   continuity-bridge status
///   continuity-bridge json
///   continuity-bridge ping
let args = Array(CommandLine.arguments.dropFirst())
let command = args.isEmpty ? "status" : args.joined(separator: " ")

let fd = socket(AF_UNIX, SOCK_STREAM, 0)
guard fd >= 0 else {
    fputs("error: failed to create unix socket\n", stderr)
    exit(1)
}
defer { close(fd) }

var addr = sockaddr_un()
addr.sun_family = sa_family_t(AF_UNIX)
let socketPath = ProtocolConstants.ipcSocketPath
let maxPathLen = MemoryLayout.size(ofValue: addr.sun_path) - 1
withUnsafeMutablePointer(to: &addr.sun_path.0) { ptr in
    _ = socketPath.withCString { cStr in strncpy(ptr, cStr, maxPathLen) }
}

let connected = withUnsafePointer(to: &addr) {
    $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
        connect(fd, $0, socklen_t(MemoryLayout<sockaddr_un>.size))
    }
}

guard connected == 0 else {
    fputs("error: ContinuityBridge daemon not running (socket \(socketPath) unavailable)\n", stderr)
    exit(2)
}

command.withCString { cStr in
    _ = write(fd, cStr, strlen(cStr))
}

var buffer = [UInt8](repeating: 0, count: 4096)
let bytesRead = read(fd, &buffer, buffer.count)
if bytesRead > 0, let text = String(bytes: buffer[0..<bytesRead], encoding: .utf8) {
    print(text, terminator: "")
} else {
    fputs("error: empty response from daemon\n", stderr)
    exit(3)
}
