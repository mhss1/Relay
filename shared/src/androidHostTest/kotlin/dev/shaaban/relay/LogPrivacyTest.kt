package dev.shaaban.relay

import kotlin.test.Test
import kotlin.test.assertEquals

class LogPrivacyTest {
    @Test
    fun keepsOnlyTheLastPartOfAddresses() {
        assertEquals("Mac found at x.x.x.23:43921", maskAddresses("Mac found at 192.168.1.23:43921"))
        assertEquals("can't reach x::1c2d: refused", maskAddresses("can't reach fe80::a1b2:1c2d%wlan0: refused"))
        assertEquals("Wi-Fi disconnected after 12s: closed", maskAddresses("Wi-Fi disconnected after 12s: closed"))
    }
}
