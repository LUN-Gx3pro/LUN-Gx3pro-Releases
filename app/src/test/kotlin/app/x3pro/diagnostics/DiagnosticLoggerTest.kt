package app.x3pro.diagnostics

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class DiagnosticLoggerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `lines from concurrent writers all reach the exported file in per-writer order`() {
        val context = mock(Context::class.java)
        `when`(context.getExternalFilesDir(null)).thenReturn(tmp.root)
        DiagnosticLogger.clearAll(context)

        val writers = (0 until 4).map { t ->
            Thread { DiagnosticLogger(context, "t$t").let { log -> repeat(500) { log.log("line $it") } } }
        }
        writers.forEach { it.start() }
        writers.forEach { it.join() }

        val lines = DiagnosticLogger(context, "export").latestLogFile().readLines()
        for (t in 0 until 4) {
            val mine = lines.filter { "[t$t] " in it }.map { it.substringAfter("line ").toInt() }
            assertEquals((0 until 500).toList(), mine)
        }
    }

    @Test
    fun `secrets are redacted in the written log file`() {
        val context = mock(Context::class.java)
        `when`(context.getExternalFilesDir(null)).thenReturn(tmp.root)
        DiagnosticLogger.clearAll(context)

        DiagnosticLogger(context, "t").log("key=AIzaSyA1234567890abcdefghijklmnop mac AA:BB:CC:DD:EE:FF")

        val text = DiagnosticLogger(context, "export").latestLogFile().readText()
        assertFalse(text.contains("AIzaSy"))
        assertFalse(text.contains("DD:EE:FF"))
    }

    @Test
    fun `redact masks api keys, mac addresses and emails but keeps normal lines`() {
        val raw = "key=AIzaSyA1234567890abcdefghijklmnop mac AA:BB:CC:DD:EE:FF mail a.b@x.com ok 127.0.0.1:5277"
        val out = DiagnosticLogger.redact(raw)
        assertFalse(out.contains("AIzaSy"))
        assertFalse(out.contains("DD:EE:FF"))
        assertFalse(out.contains("a.b@x.com"))
        assertTrue(out.contains("AA:BB:CC:XX:XX:XX"))
        assertTrue(out.contains("127.0.0.1:5277"))
    }
}
