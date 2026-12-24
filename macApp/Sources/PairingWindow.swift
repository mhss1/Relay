import AppKit
import RelayShared

/// Shows a short-lived pairing invitation as a QR code for the phone to scan.
final class PairingWindow: NSObject {
    private static let lifetime = TimeInterval(RelayConstants.shared.INVITATION_LIFETIME_SECONDS)
    private static let closeAfterPairing: TimeInterval = 2

    private let createInvitation: () -> String?
    private let confirm: (Bool) -> Void
    private var confirmation: NSAlert?
    private var confirmingCode = ""
    private lazy var window = makeWindow()
    private let qrCode = NSImageView()
    private let caption = NSTextField(wrappingLabelWithString: "")
    private var invitation: String?
    private var expiry: Timer?

    init(createInvitation: @escaping () -> String?, confirm: @escaping (Bool) -> Void) {
        self.createInvitation = createInvitation
        self.confirm = confirm
        super.init()
    }

    func show() {
        refreshInvitation()
        NSApp.activate(ignoringOtherApps: true)
        window.makeKeyAndOrderFront(nil)
    }

    /// A phone answered the invitation. It is not trusted until the user confirms that both screens show `code`.
    /// An empty code means nothing is waiting and closes a question that is still open.
    func askToConfirm(name: String, code: String) {
        guard code != confirmingCode else { return }
        confirmingCode = code
        if let confirmation {
            self.confirmation = nil
            window.endSheet(confirmation.window, returnCode: .abort)
        }
        guard !code.isEmpty else { return }

        let alert = NSAlert()
        alert.messageText = "Pair with “\(name)”?"
        alert.informativeText = "Code: \(code)\n\nClick Pair only if your phone shows the same code. If it shows a different code or an error, click Cancel."
        alert.addButton(withTitle: "Pair")
        alert.addButton(withTitle: "Cancel")
        confirmation = alert
        NSApp.activate(ignoringOtherApps: true)
        window.makeKeyAndOrderFront(nil)
        alert.beginSheetModal(for: window) { [weak self] response in
            guard let self, response != .abort else { return }
            confirmation = nil
            let accepted = response == .alertFirstButtonReturn
            confirm(accepted)
            if !accepted { cancelled() }
        }
    }

    /// The core has already invalidated the invitation, so stop showing it.
    private func cancelled() {
        expiry?.invalidate()
        invitation = nil
        qrCode.image = nil
        caption.stringValue = "Pairing cancelled. Click New Code to try again."
    }

    func paired(with name: String) {
        guard window.isVisible else { return }
        expiry?.invalidate()
        invitation = nil
        qrCode.image = NSImage(systemSymbolName: "checkmark.circle", accessibilityDescription: nil)
        caption.stringValue = "Paired with \(name)."
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.closeAfterPairing) { [weak self] in self?.window.close() }
    }

    @objc private func refreshInvitation() {
        expiry?.invalidate()
        invitation = createInvitation()
        guard let invitation else {
            qrCode.image = nil
            caption.stringValue = "This Mac is already paired. Unpair it from the menu bar first."
            return
        }
        qrCode.image = Self.qrImage(invitation)
        caption.stringValue = "In Relay on your phone, tap Scan QR code. The code expires in two minutes and works once."
        expiry = Timer.scheduledTimer(withTimeInterval: Self.lifetime, repeats: false) { [weak self] _ in
            self?.invitation = nil
            self?.qrCode.image = nil
            self?.caption.stringValue = "The code expired. Create a new one to pair."
        }
    }

    @objc private func copyInvitation() {
        guard let invitation else { return }
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(invitation, forType: .string)
        NSPasteboard.general.setData(Data(), forType: NSPasteboard.PasteboardType("org.nspasteboard.ConcealedType"))
    }

    private func makeWindow() -> NSWindow {
        let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 420, height: 480), styleMask: [.titled, .closable], backing: .buffered, defer: false)
        window.title = "Pair Phone"
        window.isReleasedWhenClosed = false
        qrCode.imageScaling = .scaleProportionallyUpOrDown
        qrCode.widthAnchor.constraint(equalToConstant: 300).isActive = true
        qrCode.heightAnchor.constraint(equalToConstant: 300).isActive = true
        caption.alignment = .center

        let buttons = NSStackView(views: [
            NSButton(title: "New Code", target: self, action: #selector(refreshInvitation)),
            NSButton(title: "Copy Invitation", target: self, action: #selector(copyInvitation)),
        ])
        let stack = NSStackView(views: [qrCode, caption, buttons])
        stack.orientation = .vertical
        stack.spacing = 16
        stack.edgeInsets = NSEdgeInsets(top: 24, left: 24, bottom: 24, right: 24)
        window.contentView = stack
        window.center()
        return window
    }

    private static func qrImage(_ text: String) -> NSImage? {
        guard let qr = try? QRCode.encode(binary: Array(text.utf8), ecl: .medium) else { return nil }
        let quietZone = 4
        let scale = 10
        let modules = qr.size + quietZone * 2
        let side = modules * scale
        guard let context = CGContext(data: nil, width: side, height: side, bitsPerComponent: 8, bytesPerRow: 0,
                                      space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return nil }
        context.setFillColor(gray: 1, alpha: 1)
        context.fill(CGRect(x: 0, y: 0, width: side, height: side))
        context.setFillColor(gray: 0, alpha: 1)
        for y in 0..<qr.size {
            for x in 0..<qr.size where qr.getModule(x: x, y: y) {
                context.fill(CGRect(x: (x + quietZone) * scale, y: (modules - 1 - quietZone - y) * scale, width: scale, height: scale))
            }
        }
        guard let image = context.makeImage() else { return nil }
        return NSImage(cgImage: image, size: NSSize(width: side, height: side))
    }
}
