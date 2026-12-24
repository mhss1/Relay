package dev.shaaban.relay

import dev.shaaban.relay.link.BleLinks
import dev.shaaban.relay.link.FrameAssembler
import dev.shaaban.relay.link.Link
import dev.shaaban.relay.link.chunks
import dev.shaaban.relay.link.frame
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BleLinkTest {

    @Test
    fun framesSurviveAnyChunking() {
        val envelopes = listOf(ByteArray(1) { 7 }, Random.nextBytes(65_536), "three".encodeToByteArray())
        val stream = envelopes.fold(ByteArray(0)) { acc, envelope -> acc + frame(envelope) }
        for (size in listOf(1, 7, 20, 180, 512)) {
            val assembler = FrameAssembler()
            val decoded = stream.chunks(size).flatMap { assembler.append(it) }
            assertEquals(envelopes.size, decoded.size)
            envelopes.zip(decoded).forEach { (expected, actual) -> assertContentEquals(expected, actual) }
        }
    }

    @Test
    fun oversizedFrameIsRejected() {
        assertFailsWith<IllegalArgumentException> { FrameAssembler().append(frame(ByteArray(65_537))) }
    }

    @Test
    fun fullSessionRunsOverSmallBluetoothChunks() = runTest {
        val relay = Harness(this)
        val (lanMac, _) = relay.pair()
        lanMac.close()
        runCurrent()

        val macRadio = FakeRadio(maxChunk = 20)
        val phoneRadio = FakeRadio(maxChunk = 20)
        macRadio.peer = phoneRadio
        phoneRadio.peer = macRadio
        BleLinks(macRadio, backgroundScope) { relay.mac.run(it) }.start()
        BleLinks(phoneRadio, backgroundScope) { relay.phone.run(it) }.start()

        macRadio.connect("ble-1")
        runCurrent()
        assertEquals(Connection.BLUETOOTH, relay.mac.status.connection)
        assertEquals(Connection.BLUETOOTH, relay.phone.status.connection)

        val large = "x".repeat(20_000)
        relay.phone.sendClipboard(large)
        runCurrent()
        assertEquals(listOf(large), relay.macEvents.clipboards)
        assertTrue(phoneRadio.sentChunks.all { it.size <= 20 })

        macRadio.dropConnection("ble-1")
        runCurrent()
        assertEquals(Connection.OFFLINE, relay.phone.status.connection)
    }

    @Test
    fun sendCancelledMidEnvelopeClosesTheLink() = runTest {
        val radio = FakeRadio(maxChunk = 20).apply {
            peer = FakeRadio(maxChunk = 20)
            confirmSends = false
        }
        var link: Link? = null
        BleLinks(radio, backgroundScope) { link = it; awaitCancellation() }.start()
        radio.connect("ble-1")
        runCurrent()

        val sending = launch { link!!.send(ByteArray(100)) }
        runCurrent()
        assertEquals(1, radio.sentChunks.size)

        sending.cancel()
        runCurrent()
        assertEquals(listOf("ble-1"), radio.disconnected)
        assertNull(link!!.receive())
    }

    private class FakeRadio(private val maxChunk: Int) : BleRadio {
        lateinit var peer: FakeRadio
        private var events: BleEvents? = null
        val sentChunks = mutableListOf<ByteArray>()
        val disconnected = mutableListOf<String>()
        /** When false, chunks are never confirmed, as if the radio were still busy. */
        var confirmSends = true

        override fun start(events: BleEvents) { this.events = events }
        override fun setActive(active: Boolean) = Unit
        override fun stop() = Unit

        override fun send(linkId: String, chunk: ByteArray) {
            check(chunk.size <= maxChunk)
            sentChunks += chunk
            peer.events?.onChunk(linkId, chunk)
            if (confirmSends) events?.onSent(linkId, true)
        }

        override fun disconnect(linkId: String) {
            disconnected += linkId
            dropConnection(linkId)
        }

        fun connect(linkId: String) {
            events?.onConnected(linkId, maxChunk)
            peer.events?.onConnected(linkId, maxChunk)
        }

        fun dropConnection(linkId: String) {
            events?.onDisconnected(linkId)
            peer.events?.onDisconnected(linkId)
        }
    }
}
