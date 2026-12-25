import ContinuityBridgeCore
import Foundation

/// Fetches ephemeral > 4 KB payloads offered via BLE `LAN_HANDOFF_REQ`, decrypts AES-256-GCM,
/// verifies SHA-256 & byte-size integrity, saves collision-free to Downloads, and returns the saved URL.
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

        // Separate short per-request connect stall timeout from generous full-file transfer timeout.
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = candidates.count > 1 ? 8.0 : 15.0
        config.timeoutIntervalForResource = 90.0
        config.waitsForConnectivity = false
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }

        var lastError: Error = URLError(.cannotConnectToHost)
        var fetchedData: Data?
        var fetchedHttp: HTTPURLResponse?

        for host in candidates {
            guard let url = URL(string: "http://\(host):\(offer.port)/transfer") else { continue }
            var request = URLRequest(url: url, timeoutInterval: config.timeoutIntervalForRequest)
            request.httpMethod = "GET"
            request.setValue(offer.token, forHTTPHeaderField: "X-Continuity-Token")
            do {
                let (data, response) = try await session.data(for: request)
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

        // Verify exact encrypted/wire byte count BEFORE AES-GCM decryption (`[S3-18]`):
        // Android's `LanTransferServer` sends `offer.byteSize = wireBytes.size` (plaintext + 28B nonce/tag).
        if offer.byteSize > 0 && UInt64(data.count) != offer.byteSize {
            throw NSError(domain: "ContinuityBridge.LAN", code: -5, userInfo: [
                NSLocalizedDescriptionKey: "Incomplete transfer for \(offer.fileName)"
            ])
        }

        // Require AES-256-GCM decryption whenever an ephemeral sessionKey was offered (prevents plaintext downgrade).
        let encHeader = http.value(forHTTPHeaderField: "X-Continuity-Enc")?.lowercased()
        let expectsEncryption = (offer.sessionKey != nil) || (encHeader == "aes-256-gcm-v1")
        var payload = data
        if expectsEncryption {
            guard encHeader == "aes-256-gcm-v1" else {
                throw NSError(domain: "ContinuityBridge.LAN", code: -4, userInfo: [
                    NSLocalizedDescriptionKey: "Encrypted transfer header missing for \(offer.fileName)"
                ])
            }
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
        let sanitizedName = sanitizeFileName(offer.fileName)
        let targetURL = uniqueDestinationURL(in: downloads, fileName: sanitizedName)
        try payload.write(to: targetURL, options: .atomic)
        return targetURL
    }

    private func sanitizeFileName(_ raw: String) -> String {
        let base = (raw as NSString).lastPathComponent
        let cleanedScalars = base.unicodeScalars.filter { scalar in
            let v = scalar.value
            return v >= 0x20 && v != 0x7F && scalar != "/" && scalar != "\\" && scalar != ":"
        }
        var cleaned = String(String.UnicodeScalarView(cleanedScalars))
            .trimmingCharacters(in: .whitespacesAndNewlines)
        while cleaned.hasPrefix(".") {
            cleaned.removeFirst()
        }
        cleaned = cleaned.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.isEmpty || cleaned == "." || cleaned == ".." {
            return "continuity_transfer"
        }
        return cleaned
    }

    private func uniqueDestinationURL(in directory: URL, fileName: String) -> URL {
        let fm = FileManager.default
        let initial = directory.appendingPathComponent(fileName)
        if !fm.fileExists(atPath: initial.path) {
            return initial
        }
        let ns = fileName as NSString
        let ext = ns.pathExtension
        let stem = ns.deletingPathExtension
        for idx in 1...999 {
            let candidateName = ext.isEmpty ? "\(stem) (\(idx))" : "\(stem) (\(idx)).\(ext)"
            let candidate = directory.appendingPathComponent(candidateName)
            if !fm.fileExists(atPath: candidate.path) {
                return candidate
            }
        }
        let fallback = ext.isEmpty ? "\(stem)-\(UUID().uuidString.prefix(6))" : "\(stem)-\(UUID().uuidString.prefix(6)).\(ext)"
        return directory.appendingPathComponent(fallback)
    }
}
