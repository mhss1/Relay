import AppKit

if CommandLine.arguments.contains("--self-test") {
    exit(SelfTests.run() ? 0 : 1)
}

let app = NSApplication.shared
let delegate = RelayApp()
app.delegate = delegate
app.run()
