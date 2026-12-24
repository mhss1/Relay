import AppKit
import RelayShared
import ServiceManagement

final class StatusMenu: NSObject, NSPopoverDelegate {
    struct Actions {
        let pair: () -> Void
        let unpair: () -> Void
        let reconnect: () -> Void
        let showLogs: () -> Void
    }

    private let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
    private let actions: Actions
    private let clipboard: ClipboardWatcher
    private var lastStatus: RelayStatus?
    private let otpLabel = NSTextField(labelWithString: "")
    private var otpDismissTimer: Timer?
    private lazy var otpPopover: NSPopover = {
        let icon = NSImageView(image: NSImage(systemSymbolName: "checkmark.circle.fill", accessibilityDescription: nil)!)
        icon.contentTintColor = .systemGreen
        otpLabel.font = .monospacedDigitSystemFont(ofSize: 14, weight: .medium)
        otpLabel.setContentCompressionResistancePriority(.required, for: .horizontal)

        let stack = NSStackView(views: [icon, otpLabel])
        stack.orientation = .horizontal
        stack.alignment = .centerY
        stack.spacing = 8
        stack.translatesAutoresizingMaskIntoConstraints = false

        let controller = NSViewController()
        controller.view = NSView()
        controller.view.addSubview(stack)
        NSLayoutConstraint.activate([
            icon.widthAnchor.constraint(equalToConstant: 18),
            icon.heightAnchor.constraint(equalToConstant: 18),
            stack.leadingAnchor.constraint(equalTo: controller.view.leadingAnchor, constant: 16),
            stack.trailingAnchor.constraint(equalTo: controller.view.trailingAnchor, constant: -16),
            stack.topAnchor.constraint(equalTo: controller.view.topAnchor, constant: 12),
            stack.bottomAnchor.constraint(equalTo: controller.view.bottomAnchor, constant: -12),
        ])

        let popover = NSPopover()
        popover.contentViewController = controller
        popover.behavior = .transient
        popover.animates = false
        popover.delegate = self
        return popover
    }()

    init(clipboard: ClipboardWatcher, actions: Actions) {
        self.clipboard = clipboard
        self.actions = actions
        super.init()
    }

    func update(_ status: RelayStatus) {
        if !status.paired { dismissOtpCopied() }
        let connected = status.connection == .lan || status.connection == .bluetooth
        item.button?.image = MenuBarIcon.image(for: status.connection)
        item.button?.appearsDisabled = !connected

        let menu = NSMenu()
        menu.addItem(label(headline(status)))
        if !status.updateHint.isEmpty { menu.addItem(label(status.updateHint)) }
        if !status.message.isEmpty { menu.addItem(label(status.message)) }
        menu.addItem(.separator())
        if status.paired {
            menu.addItem(action("Reconnect", #selector(reconnect)))
            menu.addItem(action("Unpair \(status.peerName)", #selector(unpair)))
        } else {
            menu.addItem(action("Pair Phone…", #selector(pair)))
        }
        menu.addItem(.separator())
        menu.addItem(action("Sync Clipboard", #selector(toggleClipboard), on: clipboard.enabled))
        menu.addItem(action("Launch at Login", #selector(toggleLaunchAtLogin), on: SMAppService.mainApp.status == .enabled))
        menu.addItem(.separator())
        menu.addItem(action("Show Logs", #selector(showLogs)))
        menu.addItem(action("Quit Relay", #selector(quit)))
        item.menu = menu
        lastStatus = status
    }

    func showOtpCopied(_ code: String) {
        guard item.isVisible, let button = item.button, button.window != nil else { return }
        otpDismissTimer?.invalidate()
        let popover = otpPopover
        otpLabel.stringValue = "Copied: \(code)"
        popover.contentSize = NSSize(width: max(180, otpLabel.fittingSize.width + 58), height: 44)
        if !popover.isShown {
            popover.show(relativeTo: button.bounds, of: button, preferredEdge: .minY)
        }

        // A newer OTP replaces the text and gets its own full three-second display window.
        let timer = Timer(timeInterval: 3, repeats: false) { [weak self] _ in self?.dismissOtpCopied() }
        RunLoop.main.add(timer, forMode: .common)
        otpDismissTimer = timer
    }

    func dismissOtpCopied() {
        otpDismissTimer?.invalidate()
        otpDismissTimer = nil
        // Avoid constructing a popover merely to dismiss it during startup or shutdown.
        if !otpLabel.stringValue.isEmpty { otpPopover.performClose(nil) }
    }

    func popoverDidClose(_ notification: Notification) {
        otpDismissTimer?.invalidate()
        otpDismissTimer = nil
        otpLabel.stringValue = ""
    }

    private func headline(_ status: RelayStatus) -> String {
        switch status.connection {
        case .lan: return "Connected to \(status.peerName) · Wi-Fi"
        case .bluetooth: return "Connected to \(status.peerName) · Bluetooth"
        case .connecting: return "Connecting to \(status.peerName)…"
        case .offline: return "Waiting for \(status.peerName)"
        default: return "Not paired"
        }
    }

    private func label(_ title: String) -> NSMenuItem {
        let item = NSMenuItem(title: title, action: nil, keyEquivalent: "")
        item.isEnabled = false
        return item
    }

    private func action(_ title: String, _ selector: Selector, on: Bool = false) -> NSMenuItem {
        let item = NSMenuItem(title: title, action: selector, keyEquivalent: "")
        item.target = self
        item.state = on ? .on : .off
        return item
    }

    @objc private func pair() { actions.pair() }
    @objc private func reconnect() { actions.reconnect() }
    @objc private func showLogs() { actions.showLogs() }
    @objc private func quit() { NSApp.terminate(nil) }

    @objc private func unpair() {
        let alert = NSAlert()
        alert.messageText = "Unpair “\(lastStatus?.peerName ?? "")”?"
        alert.informativeText = "You'll need to pair again."
        alert.addButton(withTitle: "Unpair").hasDestructiveAction = true
        alert.addButton(withTitle: "Cancel")
        NSApp.activate(ignoringOtherApps: true)
        if alert.runModal() == .alertFirstButtonReturn { actions.unpair() }
    }

    @objc private func toggleClipboard() {
        clipboard.enabled.toggle()
        refresh()
    }

    @objc private func toggleLaunchAtLogin() {
        let service = SMAppService.mainApp
        if service.status == .enabled { try? service.unregister() } else { try? service.register() }
        if service.status == .requiresApproval { SMAppService.openSystemSettingsLoginItems() }
        refresh()
    }

    private func refresh() {
        if let lastStatus { update(lastStatus) }
    }
}
