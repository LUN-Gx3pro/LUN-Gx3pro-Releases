package app.x3pro.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyGateTest {
    @Test fun needsThreeConsecutiveLoudFrames() {
        val g = EnergyGate()
        assertFalse(g.feed(2000)); assertFalse(g.feed(2000))
        assertTrue(g.feed(2000))
    }

    @Test fun quietFrameResetsTheRun() {
        val g = EnergyGate()
        g.feed(2000); g.feed(2000); g.feed(100)
        assertFalse(g.feed(2000)); assertFalse(g.feed(2000))
        assertTrue(g.feed(2000))
    }

    @Test fun quietCabinNeverFires() {
        val g = EnergyGate()
        repeat(500) { assertFalse(g.feed(300)) }
    }

    @Test fun steadyLoudDroneStopsFiringAfterAdaptation() {
        val g = EnergyGate()
        var fires = 0
        repeat(2000) { if (g.feed(1800)) fires++ }       // 40 s of constant engine noise
        val firesLate = (0 until 500).count { g.feed(1800) }
        assertTrue("should fire at the start", fires > 0)
        assertEquals(0, firesLate)
        // ...but real speech well above the drone still fires
        var spoke = false
        repeat(10) { if (g.feed(9000)) spoke = true }
        assertTrue(spoke)
    }

    @Test fun falseTriggerRaisesThreshold() {
        val g = EnergyGate()
        val before = g.effectiveThreshold()
        g.onFalseTrigger()
        assertTrue(g.effectiveThreshold() > before)
    }

    @Test fun averageAbsHandlesNegatives() {
        assertEquals(150, EnergyGate.averageAbs(shortArrayOf(100, -200, 100, -200), 4))
        assertEquals(0, EnergyGate.averageAbs(shortArrayOf(), 0))
    }
}

class ConversationMemoryTest {
    @Test fun keepsOnlyLastFourTurns() {
        val m = ConversationMemory()
        for (i in 1..6) m.add("q$i", "a$i")
        val s = m.snapshot()
        assertEquals(4, s.size)
        assertEquals("q3", s.first().user)
        assertEquals("a6", s.last().model)
    }

    @Test fun clearEmpties() {
        val m = ConversationMemory(); m.add("q", "a"); m.clear()
        assertTrue(m.snapshot().isEmpty())
    }
}

class TelemetryRulesTest {
    private val mins = mapOf("fajr" to 5 * 60 + 10, "dhuhr" to 12 * 60 + 30, "asr" to 15 * 60 + 45, "maghrib" to 18 * 60 + 20, "isha" to 19 * 60 + 50)

    @Test fun nextPrayerMidday() {
        val p = TelemetryRules.nextPrayer(mins, 12 * 60)!!
        assertEquals("dhuhr", p.key); assertEquals("12:30", p.time); assertEquals(30, p.minutesLeft)
    }

    @Test fun nextPrayerAfterIshaIsTomorrowsFajr() {
        val p = TelemetryRules.nextPrayer(mins, 23 * 60)!!
        assertEquals("fajr", p.key); assertEquals((1440 - 23 * 60) + 5 * 60 + 10, p.minutesLeft)
    }

    @Test fun exactlyAtPrayerTimeMovesToNext() {
        assertEquals("asr", TelemetryRules.nextPrayer(mins, 12 * 60 + 30)!!.key)
    }

    @Test fun noDataMeansNull() { assertNull(TelemetryRules.nextPrayer(emptyMap(), 100)) }

    @Test fun remainingPhrases() {
        assertEquals("45 دقيقة", TelemetryRules.remainingPhrase(45))
        assertEquals("2 ساعة", TelemetryRules.remainingPhrase(120))
        assertEquals("1 ساعة و5 دقيقة", TelemetryRules.remainingPhrase(65))
        assertEquals("أقل من دقيقة", TelemetryRules.remainingPhrase(1))
    }

    @Test fun parseVoltage() {
        assertEquals(12.4, TelemetryRules.parseVoltage("12.4V")!!, 0.001)
        assertEquals(11.6, TelemetryRules.parseVoltage("11,6 V")!!, 0.001)
        assertNull(TelemetryRules.parseVoltage("--"))
        assertNull(TelemetryRules.parseVoltage(null))
    }

    @Test fun sentences() {
        assertTrue(TelemetryRules.engineTempSentence(90).contains("طبيعية"))
        assertTrue(TelemetryRules.engineTempSentence(106).contains("مرتفعة"))
        assertEquals(TelemetryRules.NO_OBD, TelemetryRules.engineTempSentence(null))
        assertTrue(TelemetryRules.batterySentence(12.6).contains("جيد"))
        assertTrue(TelemetryRules.batterySentence(11.2).contains("منخفض"))
        val s = TelemetryRules.carStatusSentence(60, 2100, 92, 13.9, 35, 0)
        assertTrue(s.contains("60") && s.contains("2100") && s.contains("لا توجد أعطال"))
        assertEquals(TelemetryRules.NO_OBD, TelemetryRules.carStatusSentence(null, null, null, null, null, 0))
    }

    @Test fun coolantAlertNeedsTwoSamplesAndHonoursCooldown() {
        var now = 1_000_000L
        val t = TelemetryRules.AlertTracker { now }
        assertNull(t.check(106, 13.8, 2000))
        val a = t.check(107, 13.8, 2000)
        assertNotNull(a); assertEquals(TelemetryRules.AlertType.COOLANT, a!!.type)
        t.consume(a)
        now += 60_000
        assertNull(t.check(108, 13.8, 2000))
        assertNull(t.check(108, 13.8, 2000))
        now += 5 * 60_000
        assertNotNull(t.check(108, 13.8, 2000))
    }

    @Test fun batteryAlertIgnoredWhileCrankingButNotHiddenByCoolantCooldown() {
        var now = 0L
        val t = TelemetryRules.AlertTracker { now }
        repeat(5) { assertNull(t.check(80, 9.8, 300)) }                  // cranking dip
        assertNull(t.check(80, 11.2, 0))
        val b = t.check(80, 11.2, 0)
        assertEquals(TelemetryRules.AlertType.BATTERY, b!!.type)
        // coolant spoken recently must not block a battery alert
        t.consume(TelemetryRules.Alert(TelemetryRules.AlertType.COOLANT, "x"))
        assertNotNull(t.check(80, 11.2, 0))
    }

    @Test fun unconsumedAlertIsRepeated() {
        var now = 0L
        val t = TelemetryRules.AlertTracker { now }
        t.check(110, null, null)
        assertNotNull(t.check(110, null, null))
        assertNotNull(t.check(110, null, null))   // sink refused (user was talking) -> still pending
    }

    @Test fun normalValuesNeverAlert() {
        val t = TelemetryRules.AlertTracker { 0L }
        repeat(20) { assertNull(t.check(95, 13.9, 2200)) }
    }
}
