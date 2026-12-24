import AppKit
import RelayShared

final class RelayApp: NSObject, NSApplicationDelegate, RelayListener {
    private let log = FileLog()
    private lazy var bluetooth = MacBleRadio(log: log)
    private let bonjour = BonjourAdvertiser()
    private var node: RelayNode!
    private var clipboard: ClipboardWatcher!
    private var menu: StatusMenu!
    private var pairing: PairingWindow!
    private var wasPaired = false

    func applicationDidFinishLaunching(_ notification: Notification) {
        NSApp.setActivationPolicy(.accessory)
        log.write(message: "App launched")

        let storage = KeychainStorage()
        node = RelayNode(role: .mac, deviceName: Host.current().localizedName ?? "Mac", crypto: CryptoKitCrypto(storage: storage),
                         storage: storage, bluetooth: bluetooth, listener: self, log: log, lanPort: AppEnvironment.relay.lanPort)
        clipboard = ClipboardWatcher { [unowned self] text in
            if node.status.paired { _ = node.sendClipboard(text: text) }
        }
        pairing = PairingWindow(
            createInvitation: { [unowned self] in node.createInvitation(endpoint: LocalNetwork.endpoint(port: Int(node.lanPort))) },
            confirm: { [unowned self] accept in _ = node.confirmPairing(accept: accept) }
        )
        menu = StatusMenu(clipboard: clipboard, actions: .init(
            pair: { [unowned self] in pairing.show() },
            unpair: { [unowned self] in node.unpair() },
            reconnect: { [unowned self] in node.reconnect() },
            showLogs: { [log] in log.flush(); NSWorkspace.shared.open(log.directory) }
        ))
        observeSleep()

        wasPaired = node.status.paired
        menu.update(node.status)
        start()
        if !wasPaired { pairing.show() }
    }

    func applicationWillTerminate(_ notification: Notification) {
        log.write(message: "App quitting")
        stop()
        log.flush()
    }

    func onStatus(status: RelayStatus) {
        menu.update(status)
        pairing.askToConfirm(name: status.peerName, code: status.paired ? "" : status.pairingCode)
        if status.paired && !wasPaired { pairing.paired(with: status.peerName) }
        wasPaired = status.paired
    }

    func onClipboard(text: String) {
        clipboard.write(text)
    }

    func onOtpClipboard(code: String) -> Bool {
        guard clipboard.write(code, concealed: true) else { return false }
        menu.showOtpCopied(code)
        return true
    }

    func onOtpDelivery(id: String, delivery: OtpDelivery) {}

    func onOpenUrl(url: String, title: String) {
        guard let target = URL(string: url), ["http", "https"].contains(target.scheme?.lowercased()) else { return }
        NSWorkspace.shared.open(target)
    }

    func onCandidate(candidate: RelayCandidate) {}

    private func start() {
        node.start()
        bonjour.publish(deviceId: node.deviceId, port: Int(node.lanPort))
        clipboard.start()
    }

    private func stop() {
        menu.dismissOtpCopied()
        clipboard.stop()
        bonjour.stop()
        node.stop()
    }

    private func observeSleep() {
        let center = NSWorkspace.shared.notificationCenter
        center.addObserver(forName: NSWorkspace.willSleepNotification, object: nil, queue: .main) { [weak self] _ in
            self?.log.write(message: "Mac going to sleep")
            self?.stop()
        }
        center.addObserver(forName: NSWorkspace.didWakeNotification, object: nil, queue: .main) { [weak self] _ in
            self?.log.write(message: "Mac woke up")
            self?.start()
        }
    }
}
