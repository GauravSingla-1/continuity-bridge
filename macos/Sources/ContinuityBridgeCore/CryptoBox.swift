import CryptoKit
import Foundation

/// SHA-256 & AES-256-GCM helpers using Apple CryptoKit.
public enum CryptoBox {
    public static func sha256(_ data: Data) -> Data {
        Data(SHA256.hash(data: data))
    }

    public static func sha256(text: String) -> Data {
        sha256(Data(text.utf8))
    }

    public static func toHex(_ data: Data) -> String {
        data.map { String(format: "%02x", $0) }.joined()
    }

    /// Decrypts `[nonce:12B][ciphertext][tag:16B]` produced by Android `CryptoBox.encryptAesGcm`.
    public static func decryptAesGcm(key: Data, packet: Data, aad: Data? = nil) throws -> Data {
        let symKey = SymmetricKey(data: key)
        let sealed = try AES.GCM.SealedBox(combined: packet)
        if let aad = aad, !aad.isEmpty {
            return try AES.GCM.open(sealed, using: symKey, authenticating: aad)
        }
        return try AES.GCM.open(sealed, using: symKey)
    }

    public static func encryptAesGcm(key: Data, plaintext: Data, aad: Data? = nil) throws -> Data {
        let symKey = SymmetricKey(data: key)
        let sealed: AES.GCM.SealedBox
        if let aad = aad, !aad.isEmpty {
            sealed = try AES.GCM.seal(plaintext, using: symKey, authenticating: aad)
        } else {
            sealed = try AES.GCM.seal(plaintext, using: symKey)
        }
        guard let combined = sealed.combined else {
            throw CryptoKitError.underlyingCoreCryptoError(error: -1)
        }
        return combined
    }
}
