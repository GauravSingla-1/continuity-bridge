import ContinuityBridgeCore
import Foundation

/// Fetches ephemeral > 4 KB payloads offered via BLE `LAN_HANDOFF_REQ`, decrypts AES-256-GCM,
/// verifies SHA-256 integrity, saves to Downloads, and notifies the sender with `LAN_HANDOFF_DONE`.
public final class LanTransferClient: @unchecked Sendable {
    public struct Offer: Sendable {
        public let ip: String
        public let port: UInt16
        public let token: String
        public let contentType: String
        public let byteSize: UInt64
        public let fileName: String
        public let expectedSha256: Data?
        public let sessionKey: Data?

        public init(
            ip: String,
            port: UInt16,
            token: String,
            contentType: String,
            byteSize: UInt64,
            fileName: String,
            expectedSha256: Data?,
            sessionKey: Data? = nil
        ) {
            self.ip = ip
            self.port = port
            self.token = token
            self.contentType = contentType
            self.byteSize = byteSize
            self.fileName = fileName
            self.expectedSha256 = expectedSha256
            self.sessionKey = sessionKey
        }
    }

    private let pairingSecret: Data?

    public init(pairingSecret: Data? = nil) {
        self.pairingSecret = pairingSecret
    }

    public func fetch(offer: Offer) async throws -> URL {
        let candidates = offer.ip
            .split(separator: ",")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        guard !candidates.isEmpty else {
            throw URLError(.badURL)
        }

        let perHostTimeout: TimeInterval = candidates.count > 1 ? 6.0 : 30.0
        var lastError: Error = URLError(.cannotConnectToHost)
        var fetchedData: Data?
        var fetchedHttp: HTTPURLResponse?

        for host in candidates {
            guard let url = URL(string: "http://\(host):\(offer.port)/transfer") else { continue }
            var request = URLRequest(url: url, timeoutInterval: perHostTimeout)
            request.httpMethod = "GET"
            request.setValue(offer.token, forHTTPHeaderField: "X-Continuity-Token")
            do {
                let (data, response) = try await URLSession.shared.data(for: request)
                guard let http = response as? HTTPURLResponse, http.statusCode == 200 else {
                    lastError = URLError(.badServerResponse)
                    continue
                }
                fetchedData = data
                fetchedHttp = http
                break
            } catch {
                lastError = error
            }
        }

        guard let data = fetchedData, let http = fetchedHttp else {
            throw lastError
        }

        var payload = data
        if let enc = http.value(forHTTPHeaderField: "X-Continuity-Enc"),
           enc.lowercased() == "aes-256-gcm-v1" {
            guard let secret = offer.sessionKey ?? pairingSecret, secret.count == 32 else {
                throw NSError(domain: "ContinuityBridge.LAN", code: -3, userInfo: [
                    NSLocalizedDescriptionKey: "Missing AES-256 key for \(offer.fileName)"
                ])
            }
            payload = try CryptoBox.decryptAesGcm(
                key: secret,
                packet: data,
                aad: Data(offer.token.utf8)
            )
        }

        if let expected = offer.expectedSha256 {
            let actual = CryptoBox.sha256(payload)
            guard actual == expected else {
                throw NSError(domain: "ContinuityBridge.LAN", code: -2, userInfo: [
                    NSLocalizedDescriptionKey: "SHA-256 integrity check failed for \(offer.fileName)"
                ])
            }
        }

        let downloads = FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSTemporaryDirectory())
        let safeName = (offer.fileName as NSString).lastPathComponent
        let targetURL = downloads.appendingPathComponent(safeName.isEmpty ? "continuity_transfer" : safeName)
        try payload.write(to: targetURL, options: .atomic)
        return targetURL
    }
}
