import AppKit
import RelayShared

/// macOS has no pasteboard change notification, so this checks the (cheap) change counter once a second.
final class ClipboardWatcher {
    private static let concealedType = NSPasteboard.PasteboardType("org.nspasteboard.ConcealedType")
    /// Password managers mark secrets with these types; they are never sent.
    private static let skippedTypes = [concealedType, NSPasteboard.PasteboardType("org.nspasteboard.TransientType")]
    private static let disabledKey = "clipboardDisabled"
    private static let maxBytes = Int(RelayConstants.shared.MAX_CLIPBOARD_BYTES)
    private let pasteboard = NSPasteboard.general
    private let onCopy: (String) -> Void
    private var changeCount: Int
    private var timer: Timer?

    var enabled: Bool {
        get { !UserDefaults.standard.bool(forKey: Self.disabledKey) }
        set { UserDefaults.standard.set(!newValue, forKey: Self.disabledKey) }
    }

    init(onCopy: @escaping (String) -> Void) {
        self.onCopy = onCopy
        changeCount = pasteboard.changeCount
    }

    func start() {
        guard timer == nil else { return }
        changeCount = pasteboard.changeCount
        let timer = Timer(timeInterval: 1, repeats: true) { [weak self] _ in self?.poll() }
        timer.tolerance = 0.5
        RunLoop.main.add(timer, forMode: .common)
        self.timer = timer
    }

    func stop() {
        timer?.invalidate()
        timer = nil
    }

    @discardableResult
    func write(_ text: String, concealed: Bool = false) -> Bool {
        guard enabled else { return false }
        pasteboard.clearContents()
        let copied = pasteboard.setString(text, forType: .string)
        if concealed { pasteboard.setData(Data(), forType: Self.concealedType) }
        changeCount = pasteboard.changeCount
        return copied
    }

    private func poll() {
        guard pasteboard.changeCount != changeCount else { return }
        changeCount = pasteboard.changeCount
        guard enabled, !(pasteboard.types ?? []).contains(where: Self.skippedTypes.contains),
              let text = pasteboard.string(forType: .string), text.utf8.count <= Self.maxBytes else { return }
        onCopy(text)
    }
}
