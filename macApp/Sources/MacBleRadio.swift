import CoreBluetooth
import Foundation
import RelayShared

/// Bluetooth LE central for the paired phone. Scans only while active (the core activates it when the LAN is down).
final class MacBleRadio: NSObject, BleRadio, CBCentralManagerDelegate, CBPeripheralDelegate {
    private static let serviceID = CBUUID(string: AppEnvironment.relay.bleServiceUuid)
    private static let macToPhoneID = CBUUID(string: AppEnvironment.relay.bleMacToPhoneUuid)
    private static let phoneToMacID = CBUUID(string: AppEnvironment.relay.blePhoneToMacUuid)
    /// A phone that doesn't finish connecting and subscribing in this time is dropped.
    private static let setupTimeout: TimeInterval = 15
    private static let rescanDelay: TimeInterval = 2

    private var central: CBCentralManager?
    private var events: BleEvents?
    private var active = false
    private var peripheral: CBPeripheral?
    private var macToPhone: CBCharacteristic?
    private var linkId: String?
    private var linkCount = 0
    private var pendingSetup: DispatchWorkItem?
    private let log: RelayLog

    init(log: RelayLog) {
        self.log = log
        super.init()
    }

    func start(events: BleEvents) {
        self.events = events
        if central == nil { central = CBCentralManager(delegate: self, queue: .main) }
    }

    func stop() {
        setActive(active: false)
        events = nil
    }

    func setActive(active: Bool) {
        self.active = active
        if active {
            scan()
        } else {
            central?.stopScan()
            if let peripheral { central?.cancelPeripheralConnection(peripheral) }
        }
    }

    func send(linkId: String, chunk: KotlinByteArray) {
        guard linkId == self.linkId, let peripheral, let macToPhone else {
            events?.onSent(linkId: linkId, success: false)
            return
        }
        peripheral.writeValue(Data(chunk), for: macToPhone, type: .withResponse)
    }

    func disconnect(linkId: String) {
        guard linkId == self.linkId, let peripheral else { return }
        central?.cancelPeripheralConnection(peripheral)
    }

    private func scan() {
        guard active, let central, central.state == .poweredOn, peripheral == nil, !central.isScanning else { return }
        central.scanForPeripherals(withServices: [Self.serviceID])
    }

    private func reset() {
        pendingSetup?.cancel()
        if let linkId { events?.onDisconnected(linkId: linkId) }

        linkId = nil
        peripheral = nil
        macToPhone = nil

        DispatchQueue.main.asyncAfter(deadline: .now() + Self.rescanDelay) { [weak self] in self?.scan() }
    }

    private func abandon(_ peripheral: CBPeripheral) {
        central?.cancelPeripheralConnection(peripheral)
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        let states: [CBManagerState: String] = [.poweredOn: "on", .poweredOff: "off", .unauthorized: "not allowed", .unsupported: "unsupported"]
        log.write(message: "Bluetooth is \(states[central.state] ?? "unavailable")")
        if central.state == .poweredOn { scan() } else if peripheral != nil { reset() }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi: NSNumber) {
        guard self.peripheral == nil else { return }

        central.stopScan()
        self.peripheral = peripheral
        peripheral.delegate = self
        central.connect(peripheral)

        let timeout = DispatchWorkItem { [weak self] in self?.abandon(peripheral) }
        pendingSetup = timeout
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.setupTimeout, execute: timeout)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        peripheral.discoverServices([Self.serviceID])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        log.write(message: "Bluetooth: couldn't connect to the phone: \(error?.localizedDescription ?? "unknown")")
        reset()
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        if linkId != nil { log.write(message: "Bluetooth: phone disconnected: \(error?.localizedDescription ?? "closed")") }
        reset()
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == Self.serviceID }) else { return abandon(peripheral) }
        peripheral.discoverCharacteristics([Self.macToPhoneID, Self.phoneToMacID], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        let characteristics = service.characteristics ?? []
        guard let macToPhone = characteristics.first(where: { $0.uuid == Self.macToPhoneID }),
              let phoneToMac = characteristics.first(where: { $0.uuid == Self.phoneToMacID }) else { return abandon(peripheral) }

        self.macToPhone = macToPhone
        peripheral.setNotifyValue(true, for: phoneToMac)
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: Error?) {
        guard error == nil, characteristic.isNotifying else { return abandon(peripheral) }
        pendingSetup?.cancel()
        linkCount += 1
        let id = "ble-\(linkCount)"
        linkId = id
        let chunkSize = peripheral.maximumWriteValueLength(for: .withoutResponse)
        events?.onConnected(linkId: id, maxChunkSize: Int32(chunkSize))
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard error == nil, characteristic.uuid == Self.phoneToMacID, let linkId, let value = characteristic.value else { return }
        events?.onChunk(linkId: linkId, chunk: .of(value))
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard let linkId else { return }
        events?.onSent(linkId: linkId, success: error == nil)
    }
}
