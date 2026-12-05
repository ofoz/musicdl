package com.dbas.soundflow.data

import org.junit.Assert.*
import org.junit.Test

class DisplayModeTest {
    @Test fun phonesKeepTheirExistingDefaultSize() {
        listOf(320f, 360f, 411f, 480f, 599f).forEach {
            assertEquals(1f, displayScale(DisplayMode.AUTO, it), .0001f)
        }
    }

    @Test fun carResolutionProducesConsistentPhysicalSizesAcrossSystemDensities() {
        for (density in listOf(1f, 1.5f, 2f, 2.25f)) {
            val logicalShortSide = 1440f / density
            assertEquals(1440f / 520f, density * displayScale(DisplayMode.AUTO, logicalShortSide), .001f)
            assertEquals(1440f / 440f, density * displayScale(DisplayMode.CAR, logicalShortSide), .001f)
        }
    }

    @Test fun explicitModesCanRestoreCompactSizeOrIncreaseReadability() {
        val auto = displayScale(DisplayMode.AUTO, 960f)
        assertEquals(1f, displayScale(DisplayMode.STANDARD, 960f), .0001f)
        assertTrue(displayScale(DisplayMode.LARGE, 960f) > auto)
        assertTrue(displayScale(DisplayMode.CAR, 960f) > displayScale(DisplayMode.LARGE, 960f))
    }

    @Test fun enlargedLayoutsKeepAtLeast320DpAndHaveABoundedScale() {
        for (width in listOf(240f, 320f, 360f, 411f, 600f, 960f, 1440f, 3840f)) {
            for (mode in DisplayMode.entries) {
                val factor = displayScale(mode, width)
                assertTrue(factor in 1f..3.5f)
                assertTrue(width / factor >= minOf(320f, width) - .001f)
            }
        }
    }

    @Test fun invalidWindowSizesUseSafeDefaults() {
        listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY).forEach {
            assertEquals(1f, displayScale(DisplayMode.AUTO, it), .0001f)
        }
    }

    @Test fun savedValuesRoundTripAndUnknownValuesFallBackToAuto() {
        DisplayMode.entries.forEach { assertEquals(it, DisplayMode.fromValue(it.value)) }
        assertEquals(DisplayMode.AUTO, DisplayMode.fromValue(null))
        assertEquals(DisplayMode.AUTO, DisplayMode.fromValue("unknown"))
    }
}
