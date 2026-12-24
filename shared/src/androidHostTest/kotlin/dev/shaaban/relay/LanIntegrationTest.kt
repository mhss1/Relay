package dev.shaaban.relay

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.ServerSocket
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertEquals
import dev.shaaban.relay.link.LanClient
import dev.shaaban.relay.link.LanEndpoint
import dev.shaaban.relay.link.LanServer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Real Ktor WebSocket server and client over loopback. */
class LanIntegrationTest {

    @Test
    fun socketCancellationRetriesButStoppingWorkerDoesNot() = runBlocking {
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + main)
        val port = ServerSocket(0).use { it.localPort }
        val server = LanServer(port) { link -> link.receive() }
        val log = MemoryLog()
        var attempts = 0
        val client = LanClient(scope, log) {
            attempts++
            if (attempts == 1) throw CancellationException("WebSocket session cancelled")
            awaitCancellation()
        }

        try {
            withContext(main) {
                server.start()
                client.setEndpoint(LanEndpoint("127.0.0.1", port))
                client.start()
                awaitUntil { attempts >= 2 }
                assertTrue(scope.isActive)
                client.stop()
                client.wakeUp()
                delay(2_500)
                assertEquals(2, attempts)
            }
        } finally {
            withContext(main) { client.stop(); server.stop(); scope.cancel() }
            main.close()
        }
    }

    @Test
    fun pairsSyncsAndReconnectsOverWebSockets() = runBlocking {
        val executor = Executors.newSingleThreadExecutor()
        val main = executor.asCoroutineDispatcher()
        val port = ServerSocket(0).use { it.localPort }
        val macEvents = Recorder()
        val phoneEvents = Recorder()
        val mac = RelayNode(RelayRole.MAC, "Mac", JcaCrypto(), MemoryStorage(), null, macEvents, MemoryLog(), main, System::currentTimeMillis, port)
        val phone = RelayNode(RelayRole.PHONE, "Phone", JcaCrypto(), MemoryStorage(), null, phoneEvents, MemoryLog(), main, System::currentTimeMillis, port)

        withContext(main) {
            mac.start()
            phone.start()
            val invitation = assertNotNull(mac.createInvitation("127.0.0.1:$port"))
            assertTrue(phone.pair(invitation))
            awaitUntil { phone.status.pairingCode.isNotEmpty() && phone.status.pairingCode == mac.status.pairingCode }
            assertTrue(mac.confirmPairing(true))
            awaitUntil { mac.status.connection == Connection.LAN && phone.status.connection == Connection.LAN }

            phone.sendClipboard("from phone")
            mac.sendClipboard("from mac")
            assertTrue(phone.openOnPeer("https://example.com/shared", ""))
            awaitUntil {
                macEvents.clipboards == listOf("from phone") && phoneEvents.clipboards == listOf("from mac") &&
                    macEvents.urls == listOf("https://example.com/shared") && phone.status.pendingLinks == 0
            }

            mac.stop()
            awaitUntil { phone.status.connection == Connection.OFFLINE }
            mac.start()
            awaitUntil(20.seconds) { phone.status.connection == Connection.LAN }

            phone.stop()
            mac.stop()
        }
        executor.shutdown()
    }

    @Test
    fun serverStartsOnceItsPortIsFree() = runBlocking {
        val executor = Executors.newSingleThreadExecutor()
        val main = executor.asCoroutineDispatcher()
        val blocker = ServerSocket(0)
        val port = blocker.localPort
        val mac = RelayNode(RelayRole.MAC, "Mac", JcaCrypto(), MemoryStorage(), null, Recorder(), MemoryLog(), main, System::currentTimeMillis, port)

        withContext(main) {
            mac.start()
            awaitUntil { mac.status.message == "Port $port is in use; retrying" }
            blocker.close()
            awaitUntil(20.seconds) { runCatching { java.net.Socket("127.0.0.1", port).close() }.isSuccess }
            mac.stop()
        }
        executor.shutdown()
    }

    private suspend fun awaitUntil(timeout: Duration = 10.seconds, condition: () -> Boolean) = withTimeout(timeout) {
        while (!condition()) delay(20)
    }
}
