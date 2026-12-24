# How Relay works

Relay connects one Android phone to one Mac. It syncs the clipboard, sends links and one-time codes, and works over the local network or Bluetooth LE. There is no server: the two devices only talk to each other, and everything they send is end-to-end encrypted.

## The three parts

| Part | Language | What it does |
| --- | --- | --- |
| `shared` | Kotlin Multiplatform | All the logic: pairing, encryption, the protocol, connections, reconnecting, what to sync |
| `app` | Kotlin, Jetpack Compose | The Android app: UI, background service, Bluetooth peripheral, notifications |
| `macApp` | Swift, AppKit | The menu bar app: UI, Bluetooth central, Keychain, clipboard |

The Mac app links `shared` as a native framework (`RelayShared`, built with Kotlin/Native), so it doesn't need a JVM. The apps only provide platform pieces (crypto, storage, Bluetooth, clipboard) and the UI. Everything else runs in shared Kotlin code on both devices.

```mermaid
flowchart LR
    subgraph Phone["Android phone"]
        PA["app<br/>UI, background service,<br/>Bluetooth peripheral"] --> PS["shared<br/>Kotlin/JVM"]
    end
    subgraph Mac["Mac"]
        MA["macApp<br/>menu bar app,<br/>Bluetooth central"] --> MS["shared<br/>Kotlin/Native framework"]
    end
    PS <-->|"local network: WebSocket"| MS
    PS <-.->|"Bluetooth LE, fallback"| MS
```

## Layers

Each layer only knows about the one below it:

```
RelayNode        public entry point the apps call (start, pair, sendClipboard, …)
  RelayCore      runs each connection: authenticate, then send and receive messages
    SecureSession  encrypts and decrypts messages for one connection
      Link         sends and receives raw bytes: LAN (WebSocket) or Bluetooth LE
```

The platform pieces are interfaces in `RelayApi.kt`:

- `RelayCrypto`: AES-GCM, ML-KEM, signing.
- `RelayStorage`: encrypted key-value storage.
- `BleRadio`: Bluetooth.
- `RelayListener`: callbacks to the app.

Android implements them with the Keystore, JCA and Bouncy Castle. The Mac uses CryptoKit, the Secure Enclave and the Keychain.

## Connecting

### Local network

- **Mac:** runs a WebSocket server (Ktor) on port `43921`, path `/relay`, and advertises itself with Bonjour as `_relay._tcp`.
- **Phone:** connects to it. It learns the Mac's address from the pairing QR code, and Bonjour helps it find the Mac again if the address changes. While on Wi-Fi it keeps retrying, waiting 1 s at first and up to 1 minute.

Each WebSocket message carries one encrypted envelope.

### Bluetooth LE

Bluetooth is only a fallback. It runs while the devices are paired but have no LAN connection, and a new LAN connection replaces it.

The roles are reversed compared to LAN:
- **Phone:** the *peripheral*. It advertises a Relay service and hosts it (the GATT server).
- **Mac:** the *central*. It scans for that service, connects and subscribes.

The service has two characteristics, one per direction:

| UUID | Direction | How |
| --- | --- | --- |
| `7f4b0002-…` | Mac → phone | The Mac writes to it |
| `7f4b0003-…` | phone → Mac | The phone sends notifications |

Bluetooth packets are small: 20 bytes by default, up to 512 after negotiating a larger MTU. So each envelope gets a 4-byte length in front and is split into chunks. The receiver puts the chunks back together (`FrameAssembler`). Only one chunk is in flight at a time, and the next one is sent after the radio confirms the previous one.

### Keeping connections healthy

- The Mac sends a PING every 25 seconds.
- A connection that has been silent for 60 seconds is closed and replaced.
- Anything not yet delivered is sent again on the next connection.

## Pairing

Pairing happens once, over the local network:

1. **The Mac shows a QR code.** It contains:
   - the Mac's address,
   - a random secret,
   - the Mac's identity public key.

   The code expires after 2 minutes.
2. **The phone scans it and sends a pair request.** The request contains:
   - its name,
   - its identity public key,
   - a fresh ML-KEM public key,
   - a signature.
3. **The Mac answers with a new random 32-byte pairing key.** The answer is signed. The pairing key is encrypted to the phone's ML-KEM key.
4. **Both devices show a six-digit code.** It's computed from the pairing key and both identity keys. The Mac only saves the phone after the user clicks Pair, having checked that both screens show the same code.

What each step protects against:

- **The QR secret** keeps strangers on the network from joining.
- **The signatures** make sure the phone is talking to the Mac that showed the code.
- **ML-KEM** means that someone who photographed the QR code and recorded the traffic still can't recover the pairing key.
- **The six-digit code** catches someone else who scanned the same QR code.

### Identity keys

Each device has a P-256 signing key, created in the Secure Enclave on the Mac and in the Android Keystore on the phone. The private key can't be exported. After pairing, each device stores the other's public key.

## Every connection: the handshake

Each new connection, on LAN or Bluetooth, starts with three messages. The phone speaks first:

```
phone → Mac   HELLO   random challenge + fresh ML-KEM public key + protocol version
Mac → phone   PROOF   echoes the challenge, its own challenge, ML-KEM ciphertext, protocol version, signature
phone → Mac   FINISH  echoes the Mac's challenge, signature
```

HELLO and PROOF are encrypted with the handshake key, FINISH and everything after it with the new session key.

- **Both sides end up with the same session key.** It's derived from the ML-KEM shared secret and the pairing key.
- **Each side signs the handshake with its identity key.** So a copied pairing key alone isn't enough to pretend to be either device.
- **Every connection gets a new session key.** Someone who records traffic and later steals the pairing key still can't decrypt it (forward secrecy). This holds even against a future quantum computer, because ML-KEM is post-quantum.

### Different app versions

The phone and the Mac can be updated at different times, so HELLO and PROOF carry each side's `PROTOCOL_VERSION`, covered by the signatures:

- **The versions differ:** the devices still connect, and both apps say which one to update.
- **A message has an unknown `kind`:** it's ignored and the connection stays open.

## Keys

Keys are never used for two things. Each one is derived for a single purpose with HKDF-SHA256 (`protocol/KeyDerivation.kt`):

| Key | Derived from | Used for |
| --- | --- | --- |
| invitation key | QR secret | Encrypting the pair request and response |
| exchange key | QR secret + pairing ML-KEM secret | Encrypting the pairing key inside the response |
| confirmation key | pairing key | The six-digit code |
| handshake key | pairing key | Encrypting HELLO and PROOF |
| session key | pairing key + session ML-KEM secret + session id | FINISH and everything after it |

## Messages

Every message is an `Envelope`:

| Field | Purpose |
| --- | --- |
| `senderId`, `recipientId` | Which device sent it and which should receive it |
| `sessionId` | Which connection it belongs to |
| `sequence` | Its number in the session |
| `kind` | `HELLO`, `CLIPBOARD`, `OTP`, … |
| `payload` | The content for that kind |

The envelope is encoded with Protobuf and then encrypted as a whole with AES-256-GCM. On the wire it's just:

```
12-byte random nonce | ciphertext | 16-byte tag
```

Nothing is readable from outside, not even who sent it. After decrypting, the receiver checks that:
- the envelope belongs to this session and these two devices,
- its sequence number is higher than the last one it received. This stops someone from replaying a recorded message.

Envelopes are limited to 64 KB.

## What gets synced

| Feature | Direction | Behavior |
| --- | --- | --- |
| Clipboard | Mac → phone automatically; phone → Mac from a Quick Settings tile or by sharing text to Relay | Only the latest text, up to 32 KB. It's resent on reconnect and expires after 60 seconds. |
| Copied links | Mac → phone | A link copied on the Mac shows a notification on the phone, unless its site is excluded ("Continue browsing"). YouTube links get their own notification that opens the YouTube app ("Continue watching"). Each can be turned off. |
| Shared links | phone → Mac | Sharing a link to Relay opens it in the Mac's browser. It's saved and retried until the Mac confirms it, for up to 10 minutes, and it's opened only once. |
| One-time codes | phone → Mac | Read from notifications of apps you choose, copied on the phone and sent to the Mac. Only the newest code waits, and only in memory. It's retried until the Mac confirms. |

One-time code detection (`otp/OtpDetector.kt`) is plain Kotlin with no I/O:
1. It finds phrases like "verification code" (English and Arabic).
2. It looks for code-like tokens near them.
3. It rejects things that look like dates, prices or phone numbers.

## Where to start reading

- `shared/.../RelayNode.kt`: what the apps can do.
- `shared/.../RelayCore.kt`: what happens on a connection.
- `shared/.../session/Handshake.kt` and `pairing/PairingProtocol.kt`: the cryptography.
- `shared/.../link/Lan.kt` and `link/Ble.kt`: the transports.