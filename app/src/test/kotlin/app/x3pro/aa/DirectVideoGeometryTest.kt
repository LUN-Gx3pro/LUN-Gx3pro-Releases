package app.x3pro.aa

import app.x3pro.aa.AaServiceDiscovery.AaResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectVideoGeometryTest {
    private val landscape = AaResolution.values().filter { it.width > it.height }

    @Test
    fun ultrawidePanelUses1080pWithHeightMargin() {
        // 1920x720 CarbitLink panel: 1920x1080 minus 360 px is exactly the panel.
        assertEquals(AaResolution.R1920X1080 to (0 to 360), AaServiceDiscovery.directVideoGeometry(landscape, 1920, 720))
    }

    @Test
    fun sixteenByNinePanelNeedsNoMargin() {
        assertEquals(AaResolution.R1280X720 to (0 to 0), AaServiceDiscovery.directVideoGeometry(landscape, 1280, 720))
    }

    @Test
    fun narrowerPanelGetsWidthMargin() {
        // 1024x600 (~1.71:1): 1280x720 with the sides trimmed to 1228x720.
        assertEquals(AaResolution.R1280X720 to (52 to 0), AaServiceDiscovery.directVideoGeometry(landscape, 1024, 600))
    }

    @Test
    fun unknownCarSize() {
        assertNull(AaServiceDiscovery.directVideoGeometry(landscape, 0, 0))
    }
}
