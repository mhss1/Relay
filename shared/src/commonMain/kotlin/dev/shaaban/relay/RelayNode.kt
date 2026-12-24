package dev.shaaban.relay

import dev.shaaban.relay.link.BleLinks
import dev.shaaban.relay.link.LanClient
import dev.shaaban.relay.link.LanEndpoint
import dev.shaaban.relay.link.LanServer
import dev.shaaban.relay.link.Link
import dev.shaaban.relay.link.LinkKind
import dev.shaaban.relay.pairing.PeerStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

private val SERVER_RETRY_DELAY = 10.seconds

/**
 * The Relay engine for one device. The Mac serves LAN connections and scans for the phone over Bluetooth;
 * the phone connects to the Mac and advertises over Bluetooth only while the LAN is unavailable.
 *
 * Call it from the main thread. Listener callbacks are delivered on the main thread.
 */
class RelayNode internal constructor(
    role: RelayRole,
    deviceName: String,
    crypto: RelayCrypto,
    storage: RelayStorage,
    bluetooth: BleRadio?,
    listener: RelayListener,
    private val log: RelayLog,
    private val dispatcher: CoroutineDispatcher,
    clock: () -> Long,
    val lanPort: Int,
) {
    constructor(
        role: RelayRole,
        deviceName: String,
        crypto: RelayCrypto,
        storage: RelayStorage,
        bluetooth: BleRadio?,
        listener: RelayListener,
        log: RelayLog,
        lanPort: Int,
    ) : this(role, deviceName, crypto, storage, bluetooth, listener, log, Dispatchers.Main, ::epochMillis, lanPort)

    constructor(
        role: RelayRole,
        deviceName: String,
        crypto: RelayCrypto,
        storage: RelayStorage,
        bluetooth: BleRadio?,
        listener: RelayListener,
        log: RelayLog,
    ) : this(role, deviceName, crypto, storage, bluetooth, listener, log, RelayEnvironment.PRODUCTION.lanPort)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, error -> log.write("Unexpected error: $error") })
    private val store = PeerStore(storage, crypto)
    private val core = RelayCore(role, deviceName, crypto, store, listener, scope, clock, ::onBluetoothNeeded, log)
    private val lanServer = if (role == RelayRole.MAC) LanServer(lanPort, ::serve) else null
    private val lanClient = if (role == RelayRole.PHONE) LanClient(scope, log, ::serve) else null
    private val ble = bluetooth?.let { BleLinks(it, scope, ::serve) }

    private var started = false
    private var serverJob: Job? = null
    private var bluetoothNeeded = false
    private var bluetoothActive = false
    private var localNetworkAvailable: Boolean? = null

    val deviceId: String get() = store.deviceId

    val status: RelayStatus get() = core.status

    fun start() {
        if (started) return
        started = true
        log.write("Relay started")

        ble?.start()
        core.start()

        lanServer?.let { server -> serverJob = scope.launch { startServer(server) } }
        lanClient?.run {
            setEndpoint(store.endpoint?.let(LanEndpoint::parse))
            start()
        }

        applyBluetooth()
    }

    fun stop() {
        core.cancelOtp()
        if (!started) return
        started = false
        log.write("Relay stopped")

        serverJob?.cancel()
        lanServer?.let { server -> scope.launch { server.stop() } }
        lanClient?.stop()
        ble?.stop()
        bluetoothActive = false
        core.closeLinks("Relay stopped")
    }

    /** Mac: returns a single-use invitation for the QR code, or null if already paired. */
    fun createInvitation(endpoint: String): String? = try {
        core.createInvitation(endpoint)
    } catch (e: Exception) {
        core.report(e.message ?: "Could not create an invitation")
        null
    }

    /** Phone: starts pairing with a scanned invitation. Returns false if it is invalid; the status explains why. */
    fun pair(invitation: String): Boolean = perform {
        val endpoint = core.acceptInvitation(invitation)
        lanClient?.setEndpoint(endpoint)
        store.endpoint = endpoint.toString()
    }

    /**
     * Mac: call with true only after the user saw the same [RelayStatus.pairingCode] on the phone.
     * Until then the phone that answered the invitation is not stored and cannot open a session.
     */
    fun confirmPairing(accept: Boolean): Boolean = perform { core.confirmPairing(accept) }

    fun unpair() {
        perform {
            core.unpair()
            log.write("Unpaired")
            if (lanClient != null) {
                lanClient.setEndpoint(null)
                store.endpoint = null
            }
        }
    }

    fun sendClipboard(text: String): Boolean = perform { core.sendClipboard(text) }

    fun sendOtp(id: String, code: String, ttlMillis: Long): Boolean = perform { core.sendOtp(id, code, ttlMillis) }

    fun cancelOtp() = core.cancelOtp()

    /** Phone: opens [url] in the Mac's default browser, retrying until acknowledged or expired. [title] is optional. */
    fun openOnPeer(url: String, title: String): Boolean = perform { core.openOnPeer(url, title) }

    fun dismissCandidate(id: String) = core.dismissCandidate(id)

    /** Domains (and their subdomains) that never produce a suggestion, e.g. "github.com". */
    fun setExcludedDomains(domains: List<String>) = core.setExcludedDomains(domains)

    /** Drops current links and reconnects immediately. */
    fun reconnect() {
        log.write("Manual reconnect")
        core.closeLinks("manual reconnect")
        lanClient?.wakeUp()
    }

    /** Phone: the Wi-Fi network appeared, changed or disappeared. */
    fun localNetworkChanged(available: Boolean) {
        if (localNetworkAvailable != null || available) {
            log.write(if (available) "Wi-Fi network available" else "Wi-Fi network lost")
        }
        localNetworkAvailable = available

        core.closeLinks(if (available) "Wi-Fi network changed" else "Wi-Fi network lost", LinkKind.LAN)
        lanClient?.setNetworkAvailable(available)
    }

    /** Phone: Bonjour/NSD found a Relay Mac on the local network. */
    fun macDiscovered(deviceId: String, host: String, port: Int) {
        if (lanClient == null || deviceId != core.macId || core.status.connection == Connection.LAN) return

        val endpoint = LanEndpoint(host, port)
        if (endpoint.toString() != store.endpoint) log.write("Mac found at $endpoint")
        lanClient.setEndpoint(endpoint)
        perform { store.endpoint = endpoint.toString() }
    }

    private suspend fun serve(link: Link) = withContext(dispatcher) { core.run(link) }

    private suspend fun startServer(server: LanServer) {
        while (true) {
            try {
                server.start()
                log.write("Listening on port $lanPort")
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.write("Can't listen on port $lanPort: ${e.cause?.message ?: e.message}")
                core.report("Port $lanPort is in use; retrying")
                delay(SERVER_RETRY_DELAY)
            }
        }
    }

    private fun onBluetoothNeeded(needed: Boolean) {
        bluetoothNeeded = needed
        applyBluetooth()
    }

    private fun applyBluetooth() {
        val active = started && bluetoothNeeded
        if (active == bluetoothActive) return

        bluetoothActive = active
        if (started) log.write(if (active) "Bluetooth fallback on" else "Bluetooth fallback off")
        ble?.setActive(active)
    }

    private inline fun perform(action: () -> Unit): Boolean = try {
        action()
        true
    } catch (e: Exception) {
        core.report(e.message ?: "Something went wrong")
        false
    }
}

private fun epochMillis(): Long = Clock.System.now().toEpochMilliseconds()
