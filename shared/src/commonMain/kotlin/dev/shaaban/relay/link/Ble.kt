package dev.shaaban.relay.link

import dev.shaaban.relay.BleEvents
import dev.shaaban.relay.BleRadio
import dev.shaaban.relay.protocol.MAX_ENVELOPE_BYTES
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val MIN_CHUNK_SIZE = 20
private const val MAX_CHUNK_SIZE = 512
private const val MAX_QUEUED_ENVELOPES = 32
private const val HEADER_SIZE = 4
private val CHUNK_TIMEOUT = 10.seconds

/** Turns radio callbacks (from any thread) into [Link]s served on [scope]. */
internal class BleLinks(
    private val radio: BleRadio,
    private val scope: CoroutineScope,
    private val onLink: suspend (Link) -> Unit,
) : BleEvents {
    private sealed interface Event {
        val linkId: String

        class Connected(override val linkId: String, val maxChunkSize: Int) : Event
        class MaxChunkSize(override val linkId: String, val size: Int) : Event
        class Chunk(override val linkId: String, val bytes: ByteArray) : Event
        class Sent(override val linkId: String, val success: Boolean) : Event
        class Disconnected(override val linkId: String) : Event
    }

    private val events = Channel<Event>(Channel.UNLIMITED)
    private val links = mutableMapOf<String, BleLink>()
    private var loop: Job? = null

    fun start() {
        if (loop != null) return
        loop = scope.launch { for (event in events) handle(event) }
        radio.start(this)
    }

    fun setActive(active: Boolean) = radio.setActive(active)

    fun stop() {
        radio.stop()
        loop?.cancel()
        loop = null
        links.values.forEach { it.closedByRadio() }
        links.clear()
    }

    override fun onConnected(linkId: String, maxChunkSize: Int) { events.trySend(Event.Connected(linkId, maxChunkSize)) }
    override fun onMaxChunkSize(linkId: String, maxChunkSize: Int) { events.trySend(Event.MaxChunkSize(linkId, maxChunkSize)) }
    override fun onChunk(linkId: String, chunk: ByteArray) { events.trySend(Event.Chunk(linkId, chunk)) }
    override fun onSent(linkId: String, success: Boolean) { events.trySend(Event.Sent(linkId, success)) }
    override fun onDisconnected(linkId: String) { events.trySend(Event.Disconnected(linkId)) }

    private fun handle(event: Event) {
        when (event) {
            is Event.Connected -> open(event.linkId, event.maxChunkSize)
            is Event.MaxChunkSize -> links[event.linkId]?.setMaxChunkSize(event.size)
            is Event.Chunk -> links[event.linkId]?.onChunk(event.bytes)
            is Event.Sent -> links[event.linkId]?.onSent(event.success)
            is Event.Disconnected -> links.remove(event.linkId)?.closedByRadio()
        }
    }

    private fun open(linkId: String, maxChunkSize: Int) {
        links.remove(linkId)?.closedByRadio()
        val link = BleLink(linkId, radio, maxChunkSize)
        links[linkId] = link
        scope.launch {
            try {
                onLink(link)
            } finally {
                if (links[linkId] === link) links.remove(linkId)
                link.close()
            }
        }
    }
}

private class BleLink(private val id: String, private val radio: BleRadio, maxChunkSize: Int) : Link {
    override val kind = LinkKind.BLE
    /** A large envelope at a small MTU can take long; each chunk has its own deadline instead. */
    override val sendTimeout = Duration.INFINITE
    private val envelopes = Channel<ByteArray>(MAX_QUEUED_ENVELOPES)
    private val assembler = FrameAssembler()
    private val sendLock = Mutex()
    private var chunkSize = maxChunkSize.coerceIn(MIN_CHUNK_SIZE, MAX_CHUNK_SIZE)
    private var inFlight: CompletableDeferred<Boolean>? = null
    private var closed = false

    fun setMaxChunkSize(size: Int) {
        chunkSize = size.coerceIn(MIN_CHUNK_SIZE, MAX_CHUNK_SIZE)
    }

    override suspend fun receive(): ByteArray? = envelopes.receiveCatching().getOrNull()

    override suspend fun send(envelope: ByteArray) = sendLock.withLock {
        try {
            for (chunk in frame(envelope).chunks(chunkSize)) {
                check(!closed) { "Bluetooth link closed" }

                val sent = CompletableDeferred<Boolean>()
                inFlight = sent
                radio.send(id, chunk)

                if (withTimeoutOrNull(CHUNK_TIMEOUT) { sent.await() } != true) {
                    close()
                    error("Bluetooth write failed")
                }
            }
        } catch (e: CancellationException) {
            // Part of the envelope may already be on the air, and the receiver can't recover from half a frame.
            close()
            throw e
        }
    }

    fun onChunk(chunk: ByteArray) {
        val complete = try {
            assembler.append(chunk)
        } catch (_: IllegalArgumentException) {
            close()
            return
        }

        for (envelope in complete) {
            if (envelopes.trySend(envelope).isFailure) close()
        }
    }

    fun onSent(success: Boolean) {
        inFlight?.complete(success)
    }

    override fun close() {
        if (closed) return
        closedByRadio()
        radio.disconnect(id)
    }

    fun closedByRadio() {
        closed = true
        envelopes.close()
        inFlight?.complete(false)
    }
}

/** Length-prefixed (32-bit big-endian) envelopes split across BLE chunks. */
internal fun frame(envelope: ByteArray): ByteArray {
    val size = envelope.size
    val framed = ByteArray(size + HEADER_SIZE)
    framed[0] = (size ushr 24).toByte()
    framed[1] = (size ushr 16).toByte()
    framed[2] = (size ushr 8).toByte()
    framed[3] = size.toByte()
    envelope.copyInto(framed, HEADER_SIZE)
    return framed
}

internal class FrameAssembler(private val limit: Int = MAX_ENVELOPE_BYTES) {
    private val header = ByteArray(HEADER_SIZE)
    private var headerFilled = 0
    private var body: ByteArray? = null
    private var bodyFilled = 0

    fun append(bytes: ByteArray): List<ByteArray> {
        val complete = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < bytes.size) {
            val target = body
            if (target == null) {
                val count = minOf(HEADER_SIZE - headerFilled, bytes.size - offset)
                bytes.copyInto(header, headerFilled, offset, offset + count)
                headerFilled += count
                offset += count
                if (headerFilled == HEADER_SIZE) {
                    headerFilled = 0
                    body = ByteArray(readLength())
                    bodyFilled = 0
                }
            } else {
                val count = minOf(target.size - bodyFilled, bytes.size - offset)
                bytes.copyInto(target, bodyFilled, offset, offset + count)
                bodyFilled += count
                offset += count
                if (bodyFilled == target.size) {
                    complete += target
                    body = null
                }
            }
        }
        return complete
    }

    private fun readLength(): Int {
        val length = (header[0].toInt() and 0xff shl 24) or (header[1].toInt() and 0xff shl 16) or
            (header[2].toInt() and 0xff shl 8) or (header[3].toInt() and 0xff)
        require(length in 1..limit) { "Invalid frame length $length" }
        return length
    }
}

internal fun ByteArray.chunks(size: Int): List<ByteArray> =
    (indices step size).map { start -> copyOfRange(start, minOf(start + size, this.size)) }
