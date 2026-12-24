import CryptoKit
import Foundation
import RelayShared
import Security

/// The identity key is a P-256 key created inside the Secure Enclave. Only an encrypted handle to it is kept in
/// `storage`; the key itself can sign but can never be read out of this Mac.
final class CryptoKitCrypto: NSObject, RelayCrypto {
    private static let identityHandle = "relay.identity.key"
    private let storage: RelayStorage
    /// Loaded once here rather than lazily: signing runs on background threads, and a Swift `lazy var` is not thread-safe.
    private let identity: Result<SecureEnclave.P256.Signing.PrivateKey, Error>

    init(storage: RelayStorage) {
        self.storage = storage
        identity = Result { try Self.loadOrCreateIdentity(storage) }
    }

    func randomBytes(count: Int32) throws -> KotlinByteArray {
        var bytes = Data(count: Int(count))
        guard count > 0 else { return .of(bytes) }
        let status = bytes.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, Int(count), $0.baseAddress!) }
        guard status == errSecSuccess else { throw NSError(domain: NSOSStatusErrorDomain, code: Int(status)) }
        return .of(bytes)
    }

    func seal(key: KotlinByteArray, nonce: KotlinByteArray, plaintext: KotlinByteArray) throws -> KotlinByteArray {
        let box = try AES.GCM.seal(Data(plaintext), using: SymmetricKey(data: Data(key)), nonce: AES.GCM.Nonce(data: Data(nonce)))
        return .of(box.ciphertext + box.tag)
    }

    func open(key: KotlinByteArray, nonce: KotlinByteArray, ciphertext: KotlinByteArray) throws -> KotlinByteArray {
        let sealed = Data(ciphertext)
        guard sealed.count >= 16 else { throw CryptoKitError.authenticationFailure }
        let box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: Data(nonce)), ciphertext: sealed.dropLast(16), tag: sealed.suffix(16))
        return .of(try AES.GCM.open(box, using: SymmetricKey(data: Data(key))))
    }

    func kemKeyPair() throws -> KemKeyPair {
        let key = try MLKEM768.PrivateKey()
        return KemKeyPair(publicKey: .of(key.publicKey.rawRepresentation), privateKey: .of(key.seedRepresentation))
    }

    func kemEncapsulate(publicKey: KotlinByteArray) throws -> KemEncapsulation {
        let result = try MLKEM768.PublicKey(rawRepresentation: Data(publicKey)).encapsulate()
        return KemEncapsulation(ciphertext: .of(result.encapsulated), secret: .of(result.sharedSecret.withUnsafeBytes { Data($0) }))
    }

    func kemDecapsulate(privateKey: KotlinByteArray, ciphertext: KotlinByteArray) throws -> KotlinByteArray {
        let key = try MLKEM768.PrivateKey(seedRepresentation: Data(privateKey), publicKey: nil)
        return .of(try key.decapsulate(Data(ciphertext)).withUnsafeBytes { Data($0) })
    }

    func hmacSha256(key: KotlinByteArray, data: KotlinByteArray) throws -> KotlinByteArray {
        .of(Data(HMAC<SHA256>.authenticationCode(for: Data(data), using: SymmetricKey(data: Data(key)))))
    }

    func identityPublicKey() throws -> KotlinByteArray {
        .of(try identity.get().publicKey.derRepresentation)
    }

    func sign(data: KotlinByteArray) throws -> KotlinByteArray {
        .of(try identity.get().signature(for: Data(data)).derRepresentation)
    }

    func verify(publicKey: KotlinByteArray, data: KotlinByteArray, signature: KotlinByteArray) -> Bool {
        guard let key = try? P256.Signing.PublicKey(derRepresentation: Data(publicKey)),
              let parsed = try? P256.Signing.ECDSASignature(derRepresentation: Data(signature)) else { return false }
        return key.isValidSignature(parsed, for: Data(data))
    }

    private static func loadOrCreateIdentity(_ storage: RelayStorage) throws -> SecureEnclave.P256.Signing.PrivateKey {
        if let saved = storage.read(key: Self.identityHandle), let handle = Data(base64Encoded: saved),
           let key = try? SecureEnclave.P256.Signing.PrivateKey(dataRepresentation: handle) {
            return key
        }
        let key = try SecureEnclave.P256.Signing.PrivateKey()
        try storage.write(key: Self.identityHandle, value: key.dataRepresentation.base64EncodedString())
        return key
    }
}
