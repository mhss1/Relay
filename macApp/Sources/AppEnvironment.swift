import Foundation
import RelayShared

enum AppEnvironment {
    static let isDev = Bundle.main.bundleIdentifier?.hasSuffix(".dev") == true
    static let relay: RelayEnvironment = isDev ? .dev : .production
    static let keychainService = isDev ? "dev.shaaban.relay.dev" : "dev.shaaban.relay"
    static let logDirectory = isDev ? "Library/Logs/Relay Dev" : "Library/Logs/Relay"
}
