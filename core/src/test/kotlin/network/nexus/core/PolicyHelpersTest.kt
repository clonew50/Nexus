package network.nexus.core

import network.nexus.core.app.ParticipationMode
import network.nexus.core.util.TcpEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyHelpersTest {

    @Test
    fun `tcp endpoint parse and format roundtrip`() {
        val parsed = TcpEndpoint.parse("192.168.1.20:45678")
        assertEquals("192.168.1.20", parsed?.first)
        assertEquals(45678, parsed?.second)
        assertEquals("192.168.1.20:45678", TcpEndpoint.format("192.168.1.20", 45678))
        assertEquals("dev.local", TcpEndpoint.parse("dev.local:1234")?.first)
    }

    @Test
    fun `tcp endpoint rejects malformed values`() {
        assertNull(TcpEndpoint.parse("192.168.1.20"))
        assertNull(TcpEndpoint.parse("192.168.1.20:"))
        assertNull(TcpEndpoint.parse("192.168.1.20:notaport"))
        assertNull(TcpEndpoint.parse(":45678"))
        assertNull(TcpEndpoint.parse(""))
        assertNull(TcpEndpoint.parse("host:99999999999"))
    }

    @Test
    fun `participation modes gate network behaviour`() {
        assertTrue(ParticipationMode.ACTIVE.scanEnabled)
        assertTrue(ParticipationMode.ACTIVE.listenEnabled)
        assertTrue(ParticipationMode.BACKGROUND.listenEnabled)
        assertFalse(ParticipationMode.BACKGROUND.scanEnabled)
        assertFalse(ParticipationMode.BATTERY_SAVER.scanEnabled)
        assertFalse(ParticipationMode.BATTERY_SAVER.listenEnabled)
        assertFalse(ParticipationMode.OFFLINE.scanEnabled)
        assertFalse(ParticipationMode.OFFLINE.listenEnabled)
        assertEquals(15_000L, ParticipationMode.ACTIVE.keepaliveIntervalMs())
        assertEquals(60_000L, ParticipationMode.BACKGROUND.keepaliveIntervalMs())
        assertEquals(120_000L, ParticipationMode.BATTERY_SAVER.keepaliveIntervalMs())
        assertEquals(0L, ParticipationMode.OFFLINE.keepaliveIntervalMs())
    }
}
