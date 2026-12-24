import Foundation
import RelayShared

/// Connection diary in `~/Library/Logs/Relay/relay.log` (previous one in `relay.log.1`).
final class FileLog: NSObject, RelayLog {
    private static let maxBytes = 1_000_000

    let directory = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent(AppEnvironment.logDirectory)
    private lazy var file = directory.appendingPathComponent("relay.log")
    private lazy var previous = directory.appendingPathComponent("relay.log.1")
    private let queue = DispatchQueue(label: "relay.log", qos: .utility)
    private let formatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"
        return formatter
    }()

    func write(message: String) {
        let line = "\(formatter.string(from: Date()))  \(LogPrivacyKt.maskAddresses(message: message))\n"
        queue.async { [self] in append(line) }
    }

    /// Persist the explicit quit/stop reason before AppKit terminates the process.
    func flush() {
        queue.sync {}
    }

    private func append(_ line: String) {
        let manager = FileManager.default
        try? manager.createDirectory(at: directory, withIntermediateDirectories: true)

        let size = (try? manager.attributesOfItem(atPath: file.path)[.size] as? Int) ?? 0
        if size > Self.maxBytes {
            try? manager.removeItem(at: previous)
            try? manager.moveItem(at: file, to: previous)
        }

        guard let data = line.data(using: .utf8) else { return }
        if let handle = try? FileHandle(forWritingTo: file) {
            handle.seekToEndOfFile()
            handle.write(data)
            try? handle.close()
        } else {
            try? data.write(to: file)
        }
    }
}
