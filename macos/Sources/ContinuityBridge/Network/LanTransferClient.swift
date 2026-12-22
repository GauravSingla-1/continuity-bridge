import ContinuityBridgeCore
import Foundation

/// Fetches ephemeral > 4 KB payloads offered via BLE `LAN_HANDOFF_REQ`, decrypts AES-256-GCM when enabled,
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
    }

    private let pairingSecret: Data?

    public init(pairingSecret: Data? = nil) {
        self.pairingSecret = pairingSecret
    }

    public func fetch(offer: Offer) async throws -> URL {
        guard let url = URL(string: "http://\(offer.ip):\(offer.port)/transfer") else {
            throw URLError(.badURL)
        }

        var request = URLRequest(url: url, timeoutInterval: 30)
        request.httpMethod = "GET"
        request.setValue(offer.token, forHTTPHeaderField: "X-Continuity-Token")

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse, http.statusCode == 200 else {
            throw URLError(.badServerResponse)
        }

        var payload = data
        if let enc = http.value(forHTTPHeaderField: "X-Continuity-Enc"),
           enc.lowercased() == "aes-256-gcm-v1",
           let secret = pairingSecret, secret.count == 32 {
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
