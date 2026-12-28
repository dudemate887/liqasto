package com.liqasto.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class StoreFinderTest {
    private fun stores(count: Int, name: String = "ok") = List(count) { Store(name, null, null, 0.0, 0.0) }
    private fun radius(results: Map<Int, List<Store>>) = StoreFinder.search(
        0.0, 0.0, suitable = { it.name == "ok" },
        query = { _, _, radius -> results[radius] ?: throw IOException("offline") },
    ).radius

    @Test fun widensUntilThereAreEnoughSuitableStores() {
        assertEquals(2_000f, radius(mapOf(2_000 to stores(5))))
        assertEquals(10_000f, radius(mapOf(2_000 to stores(1), 10_000 to stores(5))))
        assertEquals(10_000f, radius(mapOf(2_000 to stores(9, "closed"), 10_000 to stores(5))))
        assertEquals(50_000f, radius(mapOf(2_000 to stores(0), 10_000 to stores(0), 50_000 to stores(0))))
    }

    @Test fun keepsWhatItFoundWhenAWiderSearchFails() {
        assertEquals(2_000f, radius(mapOf(2_000 to stores(1))))
        assertThrows(IOException::class.java) { radius(mapOf(2_000 to stores(1, "closed"))) }
        assertThrows(IOException::class.java) { radius(emptyMap()) }
    }
}
