@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.shaaban.relay

import dev.shaaban.relay.protocol.Kind
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OtpDeliveryTest {
    private val first = "otp-12345678901234567890"
    private val second = "otp-09876543210987654321"

    @Test fun copiesAndAcknowledgesWithoutAClipboardEcho() = runTest {
        val relay = Harness(this)
        val (_, phone) = relay.pair()
        relay.phone.sendOtp(first, "012345", 60_000)
        runCurrent()
        assertEquals(listOf("012345"), relay.macEvents.otps)
        assertEquals(listOf(first to OtpDelivery.WAITING, first to OtpDelivery.COPIED), relay.phoneEvents.deliveries)
        assertTrue(relay.phoneEvents.clipboards.isEmpty())
        assertFalse(phone.sent.last().decodeToString().contains("012345"))
    }

    @Test fun retriesLostAcknowledgementWithoutRecopyingOverNewMacContent() = runTest {
        val relay = Harness(this)
        val (mac, _) = relay.pair()
        mac.deliver = { relay.decrypt(it).kind != Kind.OTP_ACK }
        relay.phone.sendOtp(first, "123456", 60_000)
        runCurrent()
        advanceTimeBy(10_001)
        runCurrent()
        assertEquals(listOf("123456"), relay.macEvents.otps)
        mac.deliver = { true }
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(first to OtpDelivery.COPIED, relay.phoneEvents.deliveries.last())
        assertEquals(listOf("123456"), relay.macEvents.otps)
    }

    @Test fun offlineQueueContainsOnlyLatestAndExpires() = runTest {
        val relay = Harness(this)
        val (_, phone) = relay.pair()
        phone.close(); runCurrent()
        relay.phone.sendOtp(first, "123456", 60_000)
        relay.phone.sendOtp(second, "654321", 15_000)
        assertTrue(first to OtpDelivery.REPLACED in relay.phoneEvents.deliveries)
        advanceTimeBy(15_001); runCurrent()
        relay.connect()
        assertTrue(relay.macEvents.otps.isEmpty())
        assertEquals(second to OtpDelivery.EXPIRED, relay.phoneEvents.deliveries.last())
    }

    @Test fun reconnectDeliversNewestAndDoesNotReplayOlderClipboard() = runTest {
        val relay = Harness(this)
        val (_, phone) = relay.pair()
        relay.mac.sendClipboard("old mac clipboard"); relay.phone.sendClipboard("old phone clipboard"); runCurrent()
        phone.close(); runCurrent()
        advanceTimeBy(1_000)
        relay.phone.sendOtp(first, "123456", 60_000)
        relay.phone.sendOtp(second, "654321", 60_000)
        relay.connect()
        assertEquals(listOf("654321"), relay.macEvents.otps)
        assertEquals(second to OtpDelivery.COPIED, relay.phoneEvents.deliveries.last())
        assertEquals(listOf("old phone clipboard"), relay.macEvents.clipboards)
    }

    @Test fun rejectedMacWriteIsNotReportedAsCopied() = runTest {
        val relay = Harness(this)
        relay.pair()
        relay.macEvents.acceptOtp = false
        relay.phone.sendOtp(first, "123456", 60_000); runCurrent()
        assertEquals(first to OtpDelivery.REJECTED, relay.phoneEvents.deliveries.last())
    }

    @Test fun cancellingAndUnpairingPreventLaterDelivery() = runTest {
        val relay = Harness(this)
        val (_, phone) = relay.pair()
        phone.close(); runCurrent()
        relay.phone.sendOtp(first, "123456", 60_000)
        relay.phone.cancelOtp()
        relay.connect()
        assertTrue(relay.macEvents.otps.isEmpty())
        relay.phone.sendOtp(second, "654321", 60_000)
        relay.phone.unpair(); runCurrent()
        assertTrue(second to OtpDelivery.CANCELLED in relay.phoneEvents.deliveries)
    }
}
