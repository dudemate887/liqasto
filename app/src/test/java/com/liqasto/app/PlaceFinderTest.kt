package com.liqasto.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class PlaceFinderTest {
    private fun places(count: Int, name: String = "ok") = List(count) { Place(name, null, null, 0.0, 0.0) }
    private fun radius(results: Map<Int, List<Place>>) = PlaceFinder.search(
        0.0, 0.0, filter = "", suitable = { it.name == "ok" },
        query = { _, _, radius -> results[radius] ?: throw IOException("offline") },
    ).radius

    @Test fun widensUntilThereAreEnoughSuitablePlaces() {
        assertEquals(2_000f, radius(mapOf(2_000 to places(5))))
        assertEquals(10_000f, radius(mapOf(2_000 to places(1), 10_000 to places(5))))
        assertEquals(10_000f, radius(mapOf(2_000 to places(9, "closed"), 10_000 to places(5))))
        assertEquals(50_000f, radius(mapOf(2_000 to places(0), 10_000 to places(0), 50_000 to places(0))))
    }

    @Test fun keepsWhatItFoundWhenAWiderSearchFails() {
        assertEquals(2_000f, radius(mapOf(2_000 to places(1))))
        assertThrows(IOException::class.java) { radius(mapOf(2_000 to places(1, "closed"))) }
        assertThrows(IOException::class.java) { radius(emptyMap()) }
    }
}
