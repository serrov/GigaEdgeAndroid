package com.gigaedge.android.homeassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomCatalogTest {

    @Test
    fun parseInfoReadsStructuredAreas() {
        val json = """
            {"mode":"ha","connected":true,"server":"hass","version":"2026.12",
             "areas":[{"id":"living_room","name":"Гостиная","stable_id":true},
                       {"id":"kitchen","name":"Кухня","stable_id":true}]}
        """.trimIndent()
        val info = RoomCatalog.parseInfo(json)
        assertNotNull(info)
        assertEquals("ha", info!!.mode)
        assertTrue(info.connected)
        assertEquals(2, info.areas.size)
        assertEquals("Гостиная", info.areas[0].name)
        assertTrue(info.areas[0].stableId)
    }

    @Test
    fun parseInfoWithoutAreasReturnsEmptyList() {
        val info = RoomCatalog.parseInfo("""{"mode":"local","connected":false}""")
        assertNotNull(info)
        assertFalse(info!!.connected)
        assertTrue(info.areas.isEmpty())
    }

    @Test
    fun parseInfoRejectsMalformedOrBlankJson() {
        assertNull(RoomCatalog.parseInfo(""))
        assertNull(RoomCatalog.parseInfo("not json"))
    }

    @Test
    fun parseAreasDeduplicatesNormalizedNamesAndSupportsStringItems() {
        val areas = RoomCatalog.parseAreas(
            org.json.JSONArray("""[" Гостиная ", "гостиная", "Кухня"]""")
        )
        assertEquals(2, areas.size)
        assertEquals("Гостиная", areas[0].name)
        assertEquals("гостиная", areas[0].id)
        assertFalse(areas[0].stableId)
        assertEquals("Кухня", areas[1].name)
    }

    @Test
    fun normalizeIdCollapsesWhitespaceAndLowercasesCyrillic() {
        assertEquals("детская комната", RoomCatalog.normalizeId("  Детская   Комната "))
        assertEquals("room a", RoomCatalog.normalizeId("Room\tA"))
    }
}
