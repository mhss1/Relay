package dev.shaaban.relay.link

import dev.shaaban.relay.RelayEnvironment
import dev.shaaban.relay.RelayLog
import dev.shaaban.relay.SEND_TIMEOUT
import dev.shaaban.relay.protocol.MAX_ENVELOPE_BYTES
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.application.install
import io.ktor.server.application.serverConfig
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.readBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import io.ktor.client.engine.cio.CIO as ClientCIO
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.server.websocket.WebSockets as ServerWebSockets

private const val LAN_PATH = "/relay"
private val MIN_RETRY_DELAY = 1.seconds
private val MAX_RETRY_DELAY = 1.minutes
private val STABLE_CONNECTION = 15.seconds
private val SERVER_START_TIMEOUT = 5.seconds

internal data class LanEndpoint(val host: String, val port: Int) {
    override fun toString() = "$host:$port"

    companion object {
        fun parse(value: String): LanEndpoint? {
            val address = value.substringAfter("://")
            val host = address.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
            val port = address.substringAfterLast(':', "").toIntOrNull() ?: RelayEnvironment.PRODUCTION.lanPort
            return LanEndpoint(host, port).takeIf { host.isNotBlank() && port in 1..65_535 }
        }
    }
}

private class WebSocketLink(private val session: WebSocketSession) : Link {
    override val kind = LinkKind.LAN
    override val sendTimeout = SEND_TIMEOUT

    override suspend fun receive(): ByteArray? {
        while (true) {
            val received = session.incoming.receiveCatching()
            received.exceptionOrNull()?.let { throw it }
            val frame = received.getOrNull() ?: return null
            if (frame is Frame.Binary) return frame.readBytes()
        }
    }

    override suspend fun send(envelope: ByteArray) = session.send(Frame.Binary(true, envelope))

    override fun close() = session.cancel()
}

/** Mac side: accepts phone connections on every interface. */
internal class LanServer(private val port: Int, private val onLink: suspend (Link) -> Unit) {
    private val lock = Mutex()
    private var server: EmbeddedServer<*, *>? = null

    /**
     * Returns once the port is bound; throws if it is not available. When binding fails, Ktor's CIO engine
     * raises the error in its own coroutine (fatal on Kotlin/Native without a handler) and reports a
     * cancellation to the caller, which is turned into a regular failure here.
     */
    suspend fun start() = lock.withLock {
        if (server != null) return@withLock

        val config = serverConfig {
            parentCoroutineContext = SupervisorJob() + CoroutineExceptionHandler { _, _ -> }
            module {
                install(ServerWebSockets) { maxFrameSize = MAX_ENVELOPE_BYTES.toLong() }
                routing { webSocket(LAN_PATH) { onLink(WebSocketLink(this)) } }
            }
        }

        val created = embeddedServer(CIO, rootConfig = config) {
            reuseAddress = true
            connector { port = this@LanServer.port }
        }

        try {
            withTimeoutOrNull(SERVER_START_TIMEOUT) { created.startSuspend(wait = false) } ?: error("Port $port is unavailable")
        } catch (e: Throwable) {
            created.stopSuspend(gracePeriodMillis = 0, timeoutMillis = 0)
            currentCoroutineContext().ensureActive()
            throw IllegalStateException("Port $port is unavailable", e)
        }

        server = created
    }

    suspend fun stop() = lock.withLock {
        server?.stopSuspend(gracePeriodMillis = 0, timeoutMillis = 1_000)
        server = null
    }
}

/** Phone side: keeps one connection to the Mac, retrying with backoff while a local network is available. */
internal class LanClient(
    private val scope: CoroutineScope,
    private val log: RelayLog,
    private val onLink: suspend (Link) -> Unit,
) {
    private val macEndpoint = MutableStateFlow<LanEndpoint?>(null)
    private val networkAvailable = MutableStateFlow(true)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var client: HttpClient? = null
    private var loop: Job? = null
    private var lastFailure: String? = null

    fun start() {
        if (loop != null) return
        val http = HttpClient(ClientCIO) {
            install(ClientWebSockets) { maxFrameSize = MAX_ENVELOPE_BYTES.toLong() }
            engine { requestTimeout = 0 }
        }
        client = http
        loop = scope.launch { connectLoop(http) }
    }

    fun stop() {
        loop?.cancel()
        loop = null
        client?.close()
        client = null
    }

    fun setEndpoint(value: LanEndpoint?) {
        macEndpoint.value = value
        wakeUp()
    }

    fun setNetworkAvailable(available: Boolean) {
        networkAvailable.value = available
        wakeUp()
    }

    fun wakeUp() {
        wake.trySend(Unit)
    }

    private suspend fun connectLoop(http: HttpClient) {
        var retryDelay = MIN_RETRY_DELAY

        while (true) {
            val target = combine(macEndpoint, networkAvailable) { value, available -> value.takeIf { available } }
                .filterNotNull()
                .first()

            wake.tryReceive()
            val connectedFor = connectOnce(http, target)

            retryDelay = if (connectedFor >= STABLE_CONNECTION) MIN_RETRY_DELAY else (retryDelay * 2).coerceAtMost(MAX_RETRY_DELAY)
            withTimeoutOrNull(retryDelay) { wake.receive() }
        }
    }

    private suspend fun connectOnce(http: HttpClient, target: LanEndpoint): Duration {
        var connectedAt: TimeSource.Monotonic.ValueTimeMark? = null
        try {
            http.webSocket(host = target.host, port = target.port, path = LAN_PATH) {
                connectedAt = TimeSource.Monotonic.markNow()
                lastFailure = null
                onLink(WebSocketLink(this))
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
        } catch (e: Exception) {
            if (connectedAt == null) reportFailure(target, e)
        }
        return connectedAt?.elapsedNow() ?: Duration.ZERO
    }

    /** Logs unreachable-Mac errors once per distinct cause instead of on every retry. */
    private fun reportFailure(target: LanEndpoint, error: Exception) {
        val failure = "can't reach the Mac at $target: ${error.message ?: error::class.simpleName}"
        if (failure == lastFailure) return
        lastFailure = failure
        log.write("Wi-Fi $failure")
    }
}
