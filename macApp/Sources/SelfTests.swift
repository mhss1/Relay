import Foundation
import RelayShared

/// `Relay --self-test`: checks CryptoKit against the Android implementation and runs a real
/// Kotlin/Native Ktor pairing and sync round trip over loopback, without touching Keychain or the clipboard.
enum SelfTests {
    private struct Failure: Error, CustomStringConvertible { let description: String }

    static func run() -> Bool {
        do {
            try cryptoMatchesAndroid()
            try lanRoundTrip()
            try busyPortIsReported()
            print("PASS: AES-GCM, ML-KEM, HMAC and P-256 signatures match Android, the Secure Enclave key signs, tampering is rejected, pairing, clipboard, acknowledged OTPs and links work over Kotlin/Native Ktor, a busy port is retried")
            return true
        } catch {
            print("FAIL: \(error)")
            return false
        }
    }

    private static func cryptoMatchesAndroid() throws {
        let crypto = CryptoKitCrypto(storage: MemoryStorage())
        let key = KotlinByteArray.of(Data(count: 32)), nonce = KotlinByteArray.of(Data(count: 12))
        let sealed = Data(try crypto.seal(key: key, nonce: nonce, plaintext: .of(Data(count: 16))))
        try expect(hex(sealed) == "cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919", "AES-GCM known answer")
        var tampered = sealed
        tampered[0] ^= 1
        try expect((try? crypto.open(key: key, nonce: nonce, ciphertext: .of(tampered))) == nil, "tampered record rejected")

        let seed = KotlinByteArray.of(Data((0..<64).map { UInt8($0) }))
        let secret = Data(try crypto.kemDecapsulate(privateKey: seed, ciphertext: .of(Data(base64Encoded: bouncyCastleCiphertext)!)))
        try expect(hex(secret) == "913fb1980ea51f46b096412bc0064b0cad152bed7e635294878a46559a9c2bff", "ML-KEM known answer")
        let pair = try crypto.kemKeyPair()
        let sent = try crypto.kemEncapsulate(publicKey: pair.publicKey)
        try expect(Data(try crypto.kemDecapsulate(privateKey: pair.privateKey, ciphertext: sent.ciphertext)) == Data(sent.secret), "ML-KEM round trip")
        let mac = Data(try crypto.hmacSha256(key: .of(Data("Jefe".utf8)), data: .of(Data("what do ya want for nothing?".utf8))))
        try expect(hex(mac) == "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", "HMAC-SHA256 known answer")

        let message = KotlinByteArray.of(Data("Relay signature test".utf8))
        let androidKey = KotlinByteArray.of(Data(base64Encoded: "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE/O9o9mSYkmC5WuCtQWlVaJ6WfH5cALN4vEwClbRl5RnsABzk0nIwG8Vjsz47RlUuOwPbXdIXpSRs84qVLhvDzg==")!)
        let androidSignature = KotlinByteArray.of(Data(base64Encoded: "MEYCIQCXWpe8A6jFsnB5WFj31DYbMEOt5u4GBj0PFxRJyNY13gIhAOYkrzpE2ud9TZR4RXtBDiL5NPfzHAyVHya+jqkomUt3")!)
        try expect(crypto.verify(publicKey: androidKey, data: message, signature: androidSignature), "Android signature verifies")
        try expect(!crypto.verify(publicKey: androidKey, data: .of(Data("changed".utf8)), signature: androidSignature), "changed message rejected")
        let own = try crypto.sign(data: message)
        try expect(crypto.verify(publicKey: try crypto.identityPublicKey(), data: message, signature: own), "Secure Enclave signature verifies")
        try expect(!crypto.verify(publicKey: androidKey, data: message, signature: own), "signature under another key rejected")
    }

    private static func hex(_ data: Data) -> String { data.map { String(format: "%02x", $0) }.joined() }

    /// Encapsulated by Bouncy Castle (the Android implementation) for the ML-KEM-768 key whose seed is the bytes 0..63.
    private static let bouncyCastleCiphertext = "isE1/nfcSuIBnzXbYeNhZB9lSRPb7RdNqJrXGbFHvZmIIZBgSI6N9z0TqBd9z64D/ItHxoeE1e83S0kHCgELbn2T9ALhOCUV0cJDfI2IKb/S9jYB08frMrQWsv2Htk4UU2TbT7P75+c8YpMuX/nQs7mJOGTG76YWWnDyYI36A2Jgeb6Ze7L6bXG1NgAJlWXgpcikPFzCM3fjCX51BU2uccCe9DMC3Y/RH5H5j9tTiBLMklVYg+C53275V9LRekdQd2UBS/l7SRM+I9ZHb6GBp4cboUPHA3vR6qDExsX3bhPd/SSdrPEkc38EfwCp4mHIw5s/dmS7wusBW67QiaoEYRlMFxkSXtWqsX+1RnhBV4e4PD/dK16TXXJUsLK6P1bwzEVxtWFH4EyMEovbJg/WcDInGDZ9aRpaOZEv1ORQUAu3TS0eLrw1gEGsul8qTOtpdQgE2m3zzVUWbbHKUOks9h6XO+wEJ84jKhFOKN5sjV1QABs02XptkciBNwe3wSQosVVsvRHvk+LpIz4vquE9rSoaeqvBKWbyCsvX/1vVrVkvFYYl78Mc3g6sMoXzdIoXXfBPDo3PjEzZGNqmWw38vQZ209/wzelws5a/bwVTmxiKpBTX3DfFGNKITcOIUq647oxXmpRyz2i6QHefaTOJZhI0feC9FkPPTz9MoXJlqhjtE4PSmsh5cx4ZX43hWH6sHiuIfwIVifS+EMeBLD92Q6qozRXg2sARPJoe7i3aBAIxQqan9RJUIjUzlIFtRnbh+FFGxqUOw82Kq1kb7k1L/Db3W0+oBfir20qT5IQV6buEu8EscmqGz1rXMMejE67pOykhhwpgcdF4b7r4kt/SmN0YhU4wdATVEdURK6DWvR8Pd2utVfmwoaxWdQjip2hyQhJf4HKpr0E9QicC2lqvu+pZLoZjeoJ1bpNhvJAb8YuSH9bzXFZFHHBmDnxmR0xktIThajZVwecxnrn01+V5FVtwrMNssT9oqCGSG3rXWJPB1jQndxARucHWIeU0xXTSEQrf0Sj2rRx4qYbvE27gHWKIRPfa6xk7RmMmjbpL5RUo6y70n7ojvf/6GLsTBxoCmVspONawDnm8PzhE5j47qX0Y/slxKQ+tx+lfBpXMSXUW0sDNPW/e2EjQl8MzKSdpNBpQDmYl5F2/j7JCI5Z+eLFSJIaH1ZA9oDQBU7rKpSmzKIt75SVFsGaoXFLr6gDWTlmpDWi4UcXF6p2/mLrNrQc60w5IpiGmUyktmx7CEVQz7ks27FKQALEL2f982DPuPgbPpilPIxPT4PTMPd1DrbSKNrkiMbOfkNM7FL7JbzfrO/BYcqXKg8YIPev018jw0U0tR35ARtc+r0NZp2NXlKtm6rZjnzhuJcyGFNFN/h4obOOfS03ZSsjmDKW9FyxaeuWOYXL2gmrvx0CYpi3gz8rnBWkW5YJja1lVYEyAeBg="

    private static func lanRoundTrip() throws {
        let port: Int32 = 43_999
        let macEvents = Events(), phoneEvents = Events()
        let mac = RelayNode(role: .mac, deviceName: "Self-test Mac", crypto: CryptoKitCrypto(storage: MemoryStorage()), storage: MemoryStorage(),
                            bluetooth: nil, listener: macEvents, log: Silent(), lanPort: port)
        let phone = RelayNode(role: .phone, deviceName: "Self-test Phone", crypto: CryptoKitCrypto(storage: MemoryStorage()), storage: MemoryStorage(),
                              bluetooth: nil, listener: phoneEvents, log: Silent(), lanPort: port)
        mac.start()
        phone.start()
        defer {
            phone.stop()
            mac.stop()
        }
        guard let invitation = mac.createInvitation(endpoint: "127.0.0.1:\(port)") else { throw Failure(description: "no invitation") }
        try expect(phone.pair(invitation: invitation), "invitation accepted")
        try waitUntil("the same pairing code on both devices") {
            !phone.status.pairingCode.isEmpty && phone.status.pairingCode == mac.status.pairingCode
        }
        try expect(!mac.status.paired && mac.status.connection != .lan, "no session before the Mac confirms")
        try expect(mac.confirmPairing(accept: true), "pairing confirmed")
        try waitUntil("an authenticated LAN session") { mac.status.connection == .lan && phone.status.connection == .lan }

        _ = phone.sendClipboard(text: "from phone")
        _ = mac.sendClipboard(text: "from mac")
        _ = phone.openOnPeer(url: "https://example.org/relay-self-test", title: "")
        try waitUntil("clipboard and link delivery") {
            macEvents.clipboards == ["from phone"] && phoneEvents.clipboards == ["from mac"] &&
                macEvents.urls == ["https://example.org/relay-self-test"] && phone.status.pendingLinks == 0
        }
        let otpId = "self-test-otp-1234567890"
        try expect(phone.sendOtp(id: otpId, code: "012345", ttlMillis: 60_000), "OTP accepted")
        try waitUntil("acknowledged OTP delivery") {
            macEvents.otps == ["012345"] && phoneEvents.copiedOtpIds.contains(otpId)
        }
        try expect(phoneEvents.clipboards == ["from mac"], "OTP did not echo back to the phone")
    }

    private static func busyPortIsReported() throws {
        let port: Int32 = 43_998
        let blocker = socket(AF_INET, SOCK_STREAM, 0)
        defer { close(blocker) }
        var address = sockaddr_in(sin_len: UInt8(MemoryLayout<sockaddr_in>.size), sin_family: sa_family_t(AF_INET),
                                  sin_port: UInt16(port).bigEndian, sin_addr: in_addr(s_addr: INADDR_ANY), sin_zero: (0, 0, 0, 0, 0, 0, 0, 0))
        let bound = withUnsafePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(blocker, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
        }
        try expect(bound == 0 && listen(blocker, 1) == 0, "test port available")
        let mac = RelayNode(role: .mac, deviceName: "Self-test Mac", crypto: CryptoKitCrypto(storage: MemoryStorage()), storage: MemoryStorage(),
                            bluetooth: nil, listener: Events(), log: Silent(), lanPort: port)
        mac.start()
        defer { mac.stop() }
        try waitUntil("the busy port to be reported (last status: \(mac.status.message))") { mac.status.message.contains("in use") }
    }

    private static func expect(_ condition: Bool, _ what: String) throws {
        if !condition { throw Failure(description: what) }
    }

    private static func waitUntil(_ what: String, timeout: TimeInterval = 10, _ condition: () -> Bool) throws {
        let deadline = Date().addingTimeInterval(timeout)
        while !condition() {
            guard Date() < deadline else { throw Failure(description: "timed out waiting for \(what)") }
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
    }

    private final class Events: NSObject, RelayListener {
        var clipboards = [String]()
        var urls = [String]()
        var otps = [String]()
        var copiedOtpIds = Set<String>()
        func onStatus(status: RelayStatus) {}
        func onClipboard(text: String) { clipboards.append(text) }
        func onOtpClipboard(code: String) -> Bool { otps.append(code); return true }
        func onOtpDelivery(id: String, delivery: OtpDelivery) { if delivery == .copied { copiedOtpIds.insert(id) } }
        func onOpenUrl(url: String, title: String) { urls.append(url) }
        func onCandidate(candidate: RelayCandidate) {}
    }

    private final class Silent: NSObject, RelayLog {
        func write(message: String) {}
    }

    private final class MemoryStorage: NSObject, RelayStorage {
        private var values = [String: String]()
        func read(key: String) -> String? { values[key] }
        func write(key: String, value: String?) throws { values[key] = value }
    }
}
