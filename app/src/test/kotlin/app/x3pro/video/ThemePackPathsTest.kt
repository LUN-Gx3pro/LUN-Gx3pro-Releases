package app.x3pro.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ThemePackPathsTest {

    private val root = File("theme_packs")

    @Test
    fun `ids that could leave the packs folder are refused`() {
        listOf("", ".", "..", "../..", "a/b", "a\\b", "/etc").forEach {
            assertNull(it, packDirFor(root, it))
        }
    }

    @Test
    fun `sanitized ids map to a child folder`() {
        assertEquals(File(root, "neon_blue-2"), packDirFor(root, "neon_blue-2"))
    }
}
