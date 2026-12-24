package dev.shaaban.relay

import dev.shaaban.relay.link.LinkKind
import dev.shaaban.relay.pairing.PairingInvitation
import dev.shaaban.relay.pairing.Pairing
import dev.shaaban.relay.pairing.PairingProtocol
import dev.shaaban.relay.protocol.Kind
import dev.shaaban.relay.protocol.randomId
import dev.shaaban.relay.session.Handshake
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import dev.shaaban.relay.protocol.PairResponse
import dev.shaaban.relay.protocol.decode
import dev.shaaban.relay.protocol.EnvelopeCipher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RelayCoreTest {

    private fun relayTest(block: suspend TestScope.(Harness) -> Unit) = runTest { block(Harness(this)) }

    @Test
    fun pairsAndSyncsClipboardBothWays() = relayTest { relay ->
        relay.pair()
        assertEquals(Connection.LAN, relay.mac.status.connection)
        assertEquals(Connection.LAN, relay.phone.status.connection)
        assertEquals("Test Mac", relay.phone.status.peerName)

        relay.phone.sendClipboard("from phone")
        relay.mac.sendClipboard("from mac")
        runCurrent()

        assertEquals(listOf("from phone"), relay.macEvents.clipboards)
        assertEquals(listOf("from mac"), relay.phoneEvents.clipboards)
    }

    @Test
    fun recordsAreEncryptedAndTamperingDropsTheLink() = relayTest { relay ->
        val (_, phoneSide) = relay.pair()
        phoneSide.deliver = { false }
        relay.phone.sendClipboard("private clipboard")
        runCurrent()
        val envelope = phoneSide.sent.last()
        val decrypted = relay.decrypt(envelope)
        val visible = envelope.decodeToString()
        assertFalse(visible.contains("private clipboard"))
        assertFalse(visible.contains(decrypted.senderId))
        assertFalse(visible.contains(decrypted.recipientId))
        assertFalse(visible.contains(decrypted.sessionId))

        val macSide = phoneSide.peer
        macSide.inject(envelope.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() })
        runCurrent()

        assertTrue(relay.macEvents.clipboards.isEmpty())
        assertTrue(macSide.closed)
        assertEquals(Connection.OFFLINE, relay.mac.status.connection)
    }

    @Test
    fun everySessionHasItsOwnKeyAndThePairingKeyCannotReadIt() = relayTest { relay ->
        val (macSide, phoneSide) = relay.pair()
        relay.phone.sendClipboard("private clipboard")
        runCurrent()
        val envelope = phoneSide.sent.last()
        assertEquals(Kind.CLIPBOARD, relay.decrypt(envelope).kind)
        assertFails { EnvelopeCipher(relay.crypto).open(envelope, relay.pairingKey) }
        val keysSoFar = relay.crypto.derivedKeys.toList()

        macSide.close()
        runCurrent()
        val (_, nextPhoneSide) = relay.connect()
        assertEquals(Connection.LAN, relay.phone.status.connection)
        relay.phone.sendClipboard("next clipboard")
        runCurrent()
        // Both sides derive the same key for a session, and a different one for the next.
        val next = nextPhoneSide.sent.last()
        assertEquals(Kind.CLIPBOARD, relay.decrypt(next).kind)
        assertTrue(keysSoFar.none { key -> runCatching { EnvelopeCipher(relay.crypto).open(next, key) }.isSuccess })
    }

    @Test
    fun qrCodeAndRecordedPairingDoNotRevealThePairingKey() = relayTest { relay ->
        val (macSide, _) = relay.pair()
        val response = macSide.sent.map(relay::decrypt).first { it.kind == Kind.PAIR_RESPONSE }.payload.decode<PairResponse>()
        assertFails { EnvelopeCipher(relay.crypto).openBytes(response.sealedKey, relay.invitationSecret!!) }
        assertFalse(response.sealedKey.toList().windowed(relay.pairingKey.size).contains(relay.pairingKey.toList()))
    }

    @Test
    fun replayedRecordIsRejected() = relayTest { relay ->
        val (macSide, phoneSide) = relay.pair()
        relay.phone.sendClipboard("once")
        runCurrent()
        macSide.inject(phoneSide.sent.last())
        runCurrent()

        assertEquals(listOf("once"), relay.macEvents.clipboards)
        assertTrue(macSide.closed)
    }

    @Test
    fun recordFromPreviousSessionIsRejected() = relayTest { relay ->
        val (_, oldPhoneSide) = relay.pair()
        relay.phone.sendClipboard("old session")
        runCurrent()
        val captured = oldPhoneSide.sent.last()
        oldPhoneSide.close()
        runCurrent()

        val (macSide, _) = relay.connect()
        macSide.inject(captured)
        runCurrent()

        assertEquals(listOf("old session"), relay.macEvents.clipboards)
        assertTrue(macSide.closed)
    }

    @Test
    fun linkIsOpenedOnceDespiteLostAckAndRestart() = relayTest { relay ->
        val (macSide, phoneSide) = relay.pair()
        macSide.deliver = { relay.decrypt(it).kind != Kind.OPEN_URL_ACK }
        relay.phone.openOnPeer("https://example.com/article", "")
        runCurrent()
        assertEquals(listOf("https://example.com/article"), relay.macEvents.urls)
        assertEquals(1, relay.phone.status.pendingLinks)

        phoneSide.close()
        runCurrent()
        relay.restart()
        relay.connect()

        assertEquals(1, relay.macEvents.urls.size)
        assertEquals(0, relay.phone.status.pendingLinks)
    }

    @Test
    fun macCanSendAVideoToThePhoneWithItsTitle() = relayTest { relay ->
        relay.pair()
        relay.mac.openOnPeer("https://www.youtube.com/watch?v=abcdefghijk&t=95", "A video")
        runCurrent()

        assertEquals(listOf("https://www.youtube.com/watch?v=abcdefghijk&t=95"), relay.phoneEvents.urls)
        assertEquals(listOf("A video"), relay.phoneEvents.titles)
        assertEquals(0, relay.mac.status.pendingLinks)
    }

    @Test
    fun queuedLinkExpiresWhileOffline() = relayTest { relay ->
        val (_, phoneSide) = relay.pair()
        phoneSide.close()
        runCurrent()

        relay.phone.openOnPeer("https://example.com/expired", "")
        assertEquals(1, relay.phone.status.pendingLinks)
        advanceTimeBy(600_001)
        runCurrent()

        assertEquals(0, relay.phone.status.pendingLinks)
        assertEquals("A link expired before it could be delivered", relay.phone.status.message)
        relay.connect()
        assertTrue(relay.macEvents.urls.isEmpty())
    }

    @Test
    fun silentLinkIsClosedAndHealthyLinkStaysOpen() = relayTest { relay ->
        val (macSide, phoneSide) = relay.pair()
        advanceTimeBy(300_000)
        runCurrent()
        assertEquals(Connection.LAN, relay.mac.status.connection)
        assertEquals(Connection.LAN, relay.phone.status.connection)

        macSide.deliver = { false }
        phoneSide.deliver = { false }
        advanceTimeBy(61_000)
        runCurrent()

        assertTrue(macSide.closed && phoneSide.closed)
        assertEquals(Connection.OFFLINE, relay.mac.status.connection)
        assertEquals(Connection.OFFLINE, relay.phone.status.connection)
        assertTrue(relay.phoneLog.lines.last().startsWith("Wi-Fi disconnected after 6m: no traffic for 1m"), relay.phoneLog.lines.last())
    }

    @Test
    fun stalledHeartbeatWriteIsBoundedAndExplained() = relayTest { relay ->
        val (macSide, _) = relay.pair()
        macSide.beforeSend = { if (relay.decrypt(it).kind == Kind.PING) awaitCancellation() }
        advanceTimeBy(36_000)
        runCurrent()

        assertEquals(Connection.OFFLINE, relay.mac.status.connection)
        val reason = relay.macLog.lines.last()
        assertTrue(reason.contains("sending PING timed out after 10s"), reason)
    }

    @Test
    fun bluetoothWritesCanProgressForLongerThanLanWriteDeadline() = relayTest { relay ->
        val (lan, _) = relay.pair()
        lan.close()
        runCurrent()
        val (_, phoneSide) = relay.connect(LinkKind.BLE)
        phoneSide.beforeSend = { if (relay.decrypt(it).kind == Kind.CLIPBOARD) delay(11_000) }
        relay.phone.sendClipboard("slow BLE transfer")
        advanceTimeBy(11_001)
        runCurrent()
        assertEquals(Connection.BLUETOOTH, relay.phone.status.connection)
        assertEquals(listOf("slow BLE transfer"), relay.macEvents.clipboards)
    }

    @Test
    fun cancelledHeartbeatWriteClosesSessionAndReportsSocketCause() = relayTest { relay ->
        val (macSide, _) = relay.pair()
        macSide.beforeSend = { if (relay.decrypt(it).kind == Kind.PING) throw CancellationException("socket closed") }
        advanceTimeBy(26_000)
        runCurrent()

        assertEquals(Connection.OFFLINE, relay.mac.status.connection)
        val reason = relay.macLog.lines.last()
        assertTrue(reason.contains("heartbeat send cancelled"), reason)
        assertFalse(reason.contains("Relay stopped"), reason)
    }

    @Test
    fun cancelledCommandWriteClosesSessionAndRemainsQueued() = relayTest { relay ->
        val (_, phoneSide) = relay.pair()
        phoneSide.beforeSend = { if (relay.decrypt(it).kind == Kind.OPEN_URL) throw CancellationException("socket closed") }
        relay.phone.openOnPeer("https://example.com/queued", "")
        runCurrent()

        assertEquals(Connection.OFFLINE, relay.phone.status.connection)
        assertEquals(1, relay.phone.status.pendingLinks)
        assertTrue(relay.phoneLog.lines.last().contains("send cancelled: socket closed"))
        relay.connect()
        assertEquals(listOf("https://example.com/queued"), relay.macEvents.urls)
        assertEquals(0, relay.phone.status.pendingLinks)
    }

    @Test
    fun lanReplacesBluetoothAndBluetoothIsOnlyNeededWithoutLan() = relayTest { relay ->
        val (lanMac, _) = relay.pair()
        assertFalse(relay.macNeedsBluetooth)

        lanMac.close()
        runCurrent()
        assertTrue(relay.macNeedsBluetooth)

        val (bleMac, _) = relay.connect(LinkKind.BLE)
        assertEquals(Connection.BLUETOOTH, relay.mac.status.connection)

        relay.connect(LinkKind.LAN)
        assertEquals(Connection.LAN, relay.mac.status.connection)
        assertTrue(bleMac.closed)
        assertFalse(relay.macNeedsBluetooth)
    }

    @Test
    fun latestStateIsResentOverTheNextLink() = relayTest { relay ->
        val (macSide, _) = relay.pair()
        macSide.deliver = { false }
        relay.mac.sendClipboard("survives fallback")
        runCurrent()
        macSide.close()
        runCurrent()

        relay.connect(LinkKind.BLE)

        assertEquals(listOf("survives fallback"), relay.phoneEvents.clipboards)
    }

    @Test
    fun copiedLinkIsSuggestedImmediatelyUnlessExcluded() = relayTest { relay ->
        relay.pair()
        relay.phone.setExcludedDomains(listOf("https://www.GitHub.com/settings"))

        relay.mac.sendClipboard("https://github.com/JetBrains/kotlin")
        runCurrent()
        assertTrue(relay.phoneEvents.candidates.isEmpty())

        relay.mac.sendClipboard("  https://news.ycombinator.com/item?id=1 ")
        runCurrent()
        val candidate = relay.phoneEvents.candidates.single()
        assertEquals("https://news.ycombinator.com/item?id=1", candidate.url)

        relay.mac.sendClipboard("just some text")
        runCurrent()
        assertEquals(1, relay.phoneEvents.candidates.size)
        assertEquals(3, relay.phoneEvents.clipboards.size)
    }

    @Test
    fun excludedSubdomainsDoNotProduceCopiedLinkSuggestions() = relayTest { relay ->
        relay.pair()
        relay.phone.setExcludedDomains(listOf("youtube.com"))
        relay.mac.sendClipboard("https://m.youtube.com/watch?v=abcdefghijk")
        runCurrent()
        assertTrue(relay.phoneEvents.candidates.isEmpty())
        assertEquals(1, relay.phoneEvents.clipboards.size)
    }

    @Test
    fun staleStatesAreNotDeliveredAfterLongDisconnect() = relayTest { relay ->
        val (_, phoneSide) = relay.pair()
        phoneSide.close()
        runCurrent()
        relay.mac.sendClipboard("old clipboard")
        advanceTimeBy(120_001)

        relay.connect()

        assertTrue(relay.phoneEvents.clipboards.isEmpty())
        assertTrue(relay.phoneEvents.candidates.isEmpty())
    }

    @Test
    fun newerLinkReplacesOlderLinkOfSameKind() = relayTest { relay ->
        val (oldMac, oldPhone) = relay.pair()
        relay.connect()
        assertTrue(oldMac.closed && oldPhone.closed)
        relay.phone.sendClipboard("via new link")
        runCurrent()
        assertEquals(listOf("via new link"), relay.macEvents.clipboards)
    }

    @Test
    fun lostPairingResponseIsRecoveredOnReconnect() = relayTest { relay ->
        relay.phone.acceptInvitation(relay.invite())
        val (macSide, _) = relay.connect(macDelivers = { relay.decrypt(it).kind != Kind.PAIR_RESPONSE })
        val code = relay.mac.status.pairingCode
        assertTrue(code.isNotEmpty())
        assertFalse(relay.phone.status.paired)
        macSide.close()
        runCurrent()

        // The invitation is still valid, so the phone asks again and gets the same pairing and code.
        relay.connect()
        assertTrue(relay.phone.status.paired)
        assertEquals(code, relay.mac.status.pairingCode)
        assertEquals(code, relay.phone.status.pairingCode)

        relay.mac.confirmPairing(true)
        runCurrent()
        assertEquals(Connection.LAN, relay.phone.status.connection)
    }

    @Test
    fun newPhoneGetsNoSessionUntilTheMacUserConfirmsTheCode() = relayTest { relay ->
        relay.phone.acceptInvitation(relay.invite())
        relay.connect()

        val code = relay.phone.status.pairingCode
        assertTrue(Regex("\\d{3} \\d{3}").matches(code))
        assertEquals(code, relay.mac.status.pairingCode)
        assertEquals("Test Phone", relay.mac.status.peerName)
        assertFalse(relay.mac.status.paired)
        assertEquals(Connection.PAIRING, relay.mac.status.connection)
        assertEquals(Connection.CONNECTING, relay.phone.status.connection)

        relay.mac.confirmPairing(true)
        runCurrent()
        assertTrue(relay.mac.status.paired)
        assertEquals(Connection.LAN, relay.mac.status.connection)
        assertEquals(Connection.LAN, relay.phone.status.connection)
        assertEquals("", relay.mac.status.pairingCode)
        assertEquals("", relay.phone.status.pairingCode)
    }

    @Test
    fun declinedPhoneIsNotStoredAndCannotConnect() = relayTest { relay ->
        val invitation = PairingInvitation.decode(relay.invite(), relay.now)
        relay.phone.acceptInvitation(invitation.encode())
        val (macSide, _) = relay.connect()
        relay.mac.confirmPairing(false)
        runCurrent()

        assertFalse(relay.mac.status.paired)
        assertEquals("", relay.mac.status.pairingCode)
        assertTrue(macSide.closed)

        // The declined invitation no longer starts a pairing, even for another phone.
        val other = JcaCrypto()
        val (otherMacSide, otherSide) = relay.link()
        backgroundScope.launch { relay.mac.run(otherMacSide) }
        val attempt = backgroundScope.async {
            runCatching { PairingProtocol(other, EnvelopeCipher(other), other.randomId(), "Other", StandardTestDispatcher(testScheduler)).request(otherSide, invitation) }
        }
        runCurrent()
        assertTrue(attempt.await().isFailure)
        assertEquals("", relay.mac.status.pairingCode)

        relay.connect()
        assertFalse(relay.mac.status.paired)
        assertEquals(Connection.UNPAIRED, relay.mac.status.connection)
        assertEquals(Connection.OFFLINE, relay.phone.status.connection)
    }

    @Test
    fun aSecondPhoneCannotTakeOverAPairingThatWaitsForConfirmation() = relayTest { relay ->
        val invitation = PairingInvitation.decode(relay.invite(), relay.now)
        relay.phone.acceptInvitation(invitation.encode())
        relay.connect()
        val code = relay.mac.status.pairingCode

        // Someone else who saw the QR code asks with their own identity.
        val other = JcaCrypto()
        val (macSide, otherSide) = relay.link()
        backgroundScope.launch { relay.mac.run(macSide) }
        val attempt = backgroundScope.async {
            runCatching { PairingProtocol(other, EnvelopeCipher(other), other.randomId(), "Other", StandardTestDispatcher(testScheduler)).request(otherSide, invitation) }
        }
        runCurrent()

        assertTrue(attempt.await().isFailure)
        assertTrue(macSide.closed)
        assertEquals(code, relay.mac.status.pairingCode)
        assertEquals("Test Phone", relay.mac.status.peerName)
    }

    @Test
    fun stolenPairingKeyAloneCannotPoseAsEitherDevice() = relayTest { relay ->
        val (firstLink, _) = relay.pair()
        firstLink.close()
        runCurrent()
        val stolen = relay.macPairing
        val thief = JcaCrypto()

        // As the phone: the Mac accepts the pairing key but rejects the signature.
        val (macSide, thiefAsPhone) = relay.link()
        backgroundScope.launch { relay.mac.run(macSide) }
        backgroundScope.launch {
            val macView = Pairing(relay.macId, "Mac", stolen.key, peerPublicKey = relay.crypto.identityPublicKey())
            runCatching { Handshake(thief, EnvelopeCipher(thief), stolen.peerId, StandardTestDispatcher(testScheduler)).initiate(thiefAsPhone, macView) }
        }
        runCurrent()
        assertTrue(macSide.closed)
        assertEquals(Connection.OFFLINE, relay.mac.status.connection)
        assertTrue(relay.macLog.lines.any { "Phone failed authentication" in it })

        // As the Mac: the phone rejects the signature in PROOF.
        val (thiefAsMac, phoneSide) = relay.link()
        backgroundScope.launch { relay.phone.run(phoneSide) }
        backgroundScope.launch {
            val phoneView = Pairing(stolen.peerId, "Phone", stolen.key, peerPublicKey = stolen.peerPublicKey)
            val handshake = Handshake(thief, EnvelopeCipher(thief), relay.macId, StandardTestDispatcher(testScheduler))
            val hello = handshake.openHello(phoneView, thiefAsMac.receive()!!)!!
            runCatching { handshake.respond(thiefAsMac, phoneView, hello) }
        }
        runCurrent()
        assertTrue(phoneSide.closed)
        assertEquals(Connection.OFFLINE, relay.phone.status.connection)
        assertTrue(relay.phoneLog.lines.any { "Mac failed authentication" in it })
    }

    @Test
    fun expiredInvitationIsRejected() = relayTest { relay ->
        val invitation = relay.mac.createInvitation("127.0.0.1:43921")
        advanceTimeBy(121_000)
        assertTrue(runCatching { relay.phone.acceptInvitation(invitation) }.isFailure)
        assertFalse(relay.phone.status.paired)
    }

    @Test
    fun macRefusesNewInvitationsWhilePaired() = relayTest { relay ->
        relay.pair()
        assertTrue(runCatching { relay.mac.createInvitation("127.0.0.1:43921") }.isFailure)
    }
}
