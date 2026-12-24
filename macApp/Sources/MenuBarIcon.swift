import AppKit
import RelayShared

/// The menu bar icon: the app icon's stream of dots. A Bluetooth badge marks the fallback; broken in the middle while not connected.
enum MenuBarIcon {
    private static let size = NSSize(width: 18, height: 18)
    private static let badgeBox = CGRect(x: 11.0, y: 0.8, width: 6.2, height: 6.2)

    private static let connected = make(connected: true, badge: nil)
    private static let bluetooth = make(connected: true, badge: drawBluetooth)
    private static let offline = make(connected: false, badge: nil)

    static func image(for connection: Connection) -> NSImage {
        switch connection {
        case .lan: return connected
        case .bluetooth: return bluetooth
        default: return offline
        }
    }

    private static func make(connected: Bool, badge: ((CGRect) -> Void)?) -> NSImage {
        let image = NSImage(size: size, flipped: false) { _ in
            NSColor.black.set()
            for (center, radius) in dots(connected: connected) {
                NSBezierPath(ovalIn: CGRect(x: center.x - radius, y: center.y - radius, width: 2 * radius, height: 2 * radius)).fill()
            }
            badge?(badgeBox)
            return true
        }
        image.isTemplate = true
        image.accessibilityDescription = "Relay"
        return image
    }

    /// A halftone band from bottom-left to top-right, wide with big dots at the ends and thin in the middle.
    private static func dots(connected: Bool) -> [(CGPoint, CGFloat)] {
        let spacing: CGFloat = 2.1
        let length: CGFloat = 23
        let center = CGPoint(x: 9, y: 9)
        var dots: [(CGPoint, CGFloat)] = []

        for i in -7...7 {
            for j in -5...5 {
                // a runs along the band, b across it; odd rows are offset by half a dot.
                let a = CGFloat(i) * spacing + (j % 2 == 0 ? 0 : spacing / 2)
                let b = CGFloat(j) * spacing * 0.87
                let u = a / length + 0.5
                guard u >= 0, u <= 1 else { continue }

                let edge = abs(2 * u - 1)
                if !connected && edge < 0.3 { continue }

                let halfWidth = 0.7 + 4.4 * pow(edge, 1.2)
                let v = b - 1.2 * sin((u - 0.5) * .pi * 2)
                guard abs(v) <= halfWidth else { continue }

                let radius = (0.42 + 0.68 * edge) * (1 - 0.45 * abs(v) / halfWidth)
                let point = CGPoint(x: center.x + (a + b) * 0.7071, y: center.y + (a - b) * 0.7071)
                guard radius > 0.3, point.x - radius >= 0, point.x + radius <= 18, point.y - radius >= 0, point.y + radius <= 18 else { continue }
                dots.append((point, radius))
            }
        }
        return dots
    }

    private static func drawBluetooth(in box: CGRect) {
        let left = box.midX - 1.6, right = box.midX + 1.6
        let y = { (fraction: CGFloat) in box.minY + box.height * fraction }
        let rune = NSBezierPath()
        rune.move(to: CGPoint(x: left, y: y(0.27)))
        rune.line(to: CGPoint(x: right, y: y(0.73)))
        rune.line(to: CGPoint(x: box.midX, y: y(1)))
        rune.line(to: CGPoint(x: box.midX, y: y(0)))
        rune.line(to: CGPoint(x: right, y: y(0.27)))
        rune.line(to: CGPoint(x: left, y: y(0.73)))
        rune.lineWidth = 1
        rune.lineCapStyle = .round
        rune.lineJoinStyle = .round
        rune.stroke()
    }
}
