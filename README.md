<p align="center">
  <a href="https://www.gnu.org/licenses/gpl-3.0"><img alt="License: GPL v3" src="https://img.shields.io/badge/License-GPLv3-blue.svg?style=for-the-badge" /></a>
  <a href="https://github.com/mhss1/Relay/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/mhss1/Relay/total?logo=github&style=for-the-badge" /></a>
</p>

<h1 align="center">
  <img alt="Relay" src="assets/icon.png" width="180" />
  <br>
  Relay
</h1>

<h3 align="center">Reliable, efficient and encrypted sync between your Mac and Android phone.</h3>

<p align="center">
  <a href="https://apps.obtainium.imranr.dev/redirect.html?r=obtainium://add/https://github.com/mhss1/Relay"><img alt="Get it on Obtainium" src="https://github.com/ImranR98/Obtainium/blob/main/assets/graphics/badge_obtainium.png" height="80" align="middle" /></a>
  <a href="https://github.com/mhss1/Relay/releases/latest"><img alt="Get it on GitHub" src="https://github.com/mhss1/MyBrain/assets/58703865/94cbf557-b1a9-4339-b6b4-def21dde3c11" height="80" align="middle" /></a>
</p>

## Features

- Clipboard sync: text copied on the Mac is available on the phone, and the phone can send its clipboard to the Mac from a Quick Settings tile.
- One-time codes: codes from the notifications of apps you choose are copied and sent to the Mac automatically.
- Continue browsing: a link copied on the Mac shows a notification on the phone to open it. YouTube links open in the YouTube app ("Continue watching").
- Share any link from the phone to open it in the Mac's browser, or any text to copy it to the Mac's clipboard.
- No server and no account. The two devices talk directly over the local network, and fall back to Bluetooth LE when there is no network.
- End-to-end encrypted with post-quantum key exchange (ML-KEM).
- Built to run all day in the background: reconnects on its own after network changes, sleep and restarts, without losing or duplicating messages, and costs almost nothing while idle.
- Native Mac menu bar app.

If you're interested in how Relay works under the hood, take a look at [ARCHITECTURE.md](ARCHITECTURE.md).

## Requirements

- Android 14 or newer.
- macOS 26 or newer on Apple Silicon.
- Both devices on the same local network for pairing.

## Installation

- **Android:** download the APK from the [latest release](https://github.com/mhss1/Relay/releases/latest), or add the repository to Obtainium.
- **Mac:** download the DMG from the [latest release](https://github.com/mhss1/Relay/releases/latest) and drag Relay to Applications. The app isn't notarized by Apple, so the first time you open it macOS will block it. Go to **System Settings → Privacy & Security** and click **Open Anyway**.

## Technologies

- Kotlin Multiplatform: all protocol, sync and connection logic is shared between Android and macOS.
- Kotlin/Native framework used from Swift on the Mac.
- Jetpack Compose and Material 3 for the Android app.
- Native AppKit menu bar app in Swift.
- Ktor server and client with WebSockets for local network connections.
- Bonjour / Network Service Discovery for finding the Mac on the network.
- Bluetooth LE (CoreBluetooth central on the Mac, GATT server on Android) as a fallback transport.
- Kotlinx Serialization Protobuf for the wire format.
- AES-256-GCM, ML-KEM, P-256 signatures and HKDF-SHA256.
- CryptoKit, Secure Enclave and Keychain on the Mac; Android Keystore, JCA and Bouncy Castle on Android.
- Kotlin Coroutines and Flows.
- Koin
- ZXing for scanning pairing QR codes.

---

**Note:** Relay is not open to contributions, so pull requests won't be accepted. The project focuses on reliability. New features may be added over time.

Relay's encryption follows established designs and is tested, but it hasn't been independently audited. It's provided as is, without warranty; see the [license](LICENSE).
