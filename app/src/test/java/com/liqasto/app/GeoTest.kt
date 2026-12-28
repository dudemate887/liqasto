package com.liqasto.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class GeoTest {
    // Rows are east, north, up; columns are the phone's right, top and screen directions.
    @Test fun flatPhoneUsesItsTopEdge() {
        assertEquals(0f, Geo.heading(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)), 0.01f)
        assertEquals(90f, Geo.heading(floatArrayOf(0f, 1f, 0f, -1f, 0f, 0f, 0f, 0f, 1f)), 0.01f)
    }

    @Test fun uprightPhoneUsesItsBack() {
        // Back faces north, so the screen faces south and the top edge points up.
        assertEquals(0f, Geo.heading(floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)), 0.01f)
        // Back faces west, so the screen faces east.
        assertEquals(270f, Geo.heading(floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f)), 0.01f)
    }

    @Test fun searchesAgainOnlyWhenACloserStoreCouldExist() {
        assertFalse(Geo.needsNewSearch(2000f, 50_000f, 500f, 1000f))
        assertTrue(Geo.needsNewSearch(2000f, 50_000f, 1500f, 1000f))
        assertTrue(Geo.needsNewSearch(2000f, 50_000f, 0f, null))
        assertFalse(Geo.needsNewSearch(50_000f, 50_000f, 100f, null))
        assertTrue(Geo.needsNewSearch(50_000f, 50_000f, 6_000f, null))
    }

    @Test fun formatsDistances() {
        assertEquals("345 m", Geo.formatDistance(343f, Locale.US))
        assertEquals("1.0 km", Geo.formatDistance(999f, Locale.US))
    }
}
