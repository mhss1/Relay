import Darwin
import dnssd
import Foundation
import RelayShared

enum LocalNetwork {
    /// The Mac's IPv4 address on Wi-Fi/Ethernet, used in pairing invitations.
    static func endpoint(port: Int) -> String {
        var interfaces: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&interfaces) == 0 else { return "\(ProcessInfo.processInfo.hostName):\(port)" }
        defer { freeifaddrs(interfaces) }
        var cursor = interfaces
        while let entry = cursor?.pointee {
            defer { cursor = entry.ifa_next }
            guard let address = entry.ifa_addr, address.pointee.sa_family == UInt8(AF_INET),
                  entry.ifa_flags & UInt32(IFF_UP) != 0, entry.ifa_flags & UInt32(IFF_LOOPBACK) == 0,
                  String(cString: entry.ifa_name).hasPrefix("en") else { continue }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if getnameinfo(address, socklen_t(address.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) == 0 {
                return "\(String(cString: host)):\(port)"
            }
        }
        return "\(ProcessInfo.processInfo.hostName):\(port)"
    }
}

/// Advertises `_relay._tcp` so the phone finds the Mac again after its address changes.
final class BonjourAdvertiser {
    private var registration: DNSServiceRef?

    func publish(deviceId: String, port: Int) {
        stop()
        var txt = TXTRecordRef()
        TXTRecordCreate(&txt, 0, nil)
        defer { TXTRecordDeallocate(&txt) }
        let value = Array(deviceId.utf8)
        TXTRecordSetValue(&txt, RelayConstants.shared.BONJOUR_DEVICE_ID_KEY, UInt8(value.count), value)
        var reference: DNSServiceRef?
        let status = DNSServiceRegister(&reference, 0, 0, deviceId, AppEnvironment.relay.bonjourServiceType, nil, nil, UInt16(port).bigEndian,
                                        TXTRecordGetLength(&txt), TXTRecordGetBytesPtr(&txt), nil, nil)
        if status == kDNSServiceErr_NoError { registration = reference }
    }

    func stop() {
        if let registration { DNSServiceRefDeallocate(registration) }
        registration = nil
    }
}
