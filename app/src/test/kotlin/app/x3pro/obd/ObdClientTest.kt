package app.x3pro.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdClientTest {

    @Test
    fun `parseRpm decodes valid ELM327 410C responses`() {
        assertEquals(750, ObdClient.parseRpm("410C0BB8"))
        assertEquals(2000, ObdClient.parseRpm("SEARCHING...410C1F40"))
    }

    @Test
    fun `parseRpm returns null on malformed or truncated input`() {
        assertNull(ObdClient.parseRpm("NODATA"))
        assertNull(ObdClient.parseRpm("410C0B"))
        assertNull(ObdClient.parseRpm("410CZZZZ"))
    }

    @Test
    fun `parseOneByte decodes speed and coolant headers`() {
        assertEquals(64, ObdClient.parseOneByte("410D40", "410D"))
        assertEquals(130, ObdClient.parseOneByte("410582", "4105"))
        assertNull(ObdClient.parseOneByte("4105", "4105"))
        assertNull(ObdClient.parseOneByte("ERROR", "410D"))
    }

    @Test
    fun `parseVoltage extracts voltage and rejects garbage`() {
        assertEquals("13.8V", ObdClient.parseVoltage("ATRV13.8V"))
        assertNull(ObdClient.parseVoltage("?"))
    }

    @Test
    fun `parseDtcs decodes trouble codes and ignores padding`() {
        assertEquals(listOf("P0301", "C0123"), ObdClient.parseDtcs("43030141230000"))
        assertTrue(ObdClient.parseDtcs("430000").isEmpty())
        assertTrue(ObdClient.parseDtcs("NODATA").isEmpty())
    }
}
