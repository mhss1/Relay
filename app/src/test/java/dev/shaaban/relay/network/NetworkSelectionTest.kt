package dev.shaaban.relay.network

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkSelectionTest {
    @Test
    fun temporaryWifiDirectNetworkDoesNotInterruptHomeWifi() {
        val changes = mutableListOf<Int?>()
        val selection = NetworkSelection<Int>(changes::add)
        selection.update(178, true)
        selection.update(180, true)
        selection.update(180, false)
        assertEquals(178, selection.current)
        assertEquals(listOf(178), changes)
        selection.update(178, false)
        assertEquals(listOf(178, null), changes)
    }

    @Test
    fun losingSelectedNetworkFallsBackWithoutReportingOffline() {
        val changes = mutableListOf<String?>()
        val selection = NetworkSelection<String>(changes::add)
        selection.update("wifi", true)
        selection.update("ethernet", true)
        assertEquals("wifi", selection.current)
        selection.update("wifi", false)
        assertEquals("ethernet", selection.current)
        assertEquals(listOf("wifi", "ethernet"), changes)
        selection.update("ethernet", false)
        assertEquals(listOf("wifi", "ethernet", null), changes)
    }

    @Test
    fun duplicateAndLateCallbacksDoNotCauseExtraChanges() {
        val changes = mutableListOf<Int?>()
        val selection = NetworkSelection<Int>(changes::add)
        selection.update(178, true)
        selection.update(178, true)
        selection.update(999, false)
        assertEquals(listOf(178), changes)
        selection.clear()
        selection.update(178, false)
        selection.update(180, true)
        selection.update(180, false)
        assertEquals(listOf(178, 180, null), changes)
    }
}
