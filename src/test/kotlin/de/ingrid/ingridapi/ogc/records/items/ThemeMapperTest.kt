package de.ingrid.ingridapi.ogc.records.items

import kotlin.test.Test
import kotlin.test.assertEquals

class ThemeMapperTest {
    @Test
    fun `maps topic categories and matching keywords to data themes`() {
        assertEquals(
            setOf("AGRI", "ENVI", "ECON", "ENER", "TECH", "REGI", "GOVE", "JUST", "SOCI"),
            ThemeMapper.mapThemes(
                listOf(" farming ", "economy", "planningCadastre"),
                listOf("Energiequellen", "Flurstücke/Grundstücke", "SOCI"),
            ),
        )
    }

    @Test
    fun `accepts corrected ISO topic category names and original spellings`() {
        assertEquals(
            setOf("ENVI", "TECH", "GOVE", "REGI", "AGRI"),
            ThemeMapper.mapThemes(
                listOf(
                    "climatologyMeteorologyAtmosphere",
                    "climatologyMeteorology Atmosphere",
                    "imageryBaseMapsEarthCover ",
                ),
                emptyList(),
            ),
        )
    }
}
