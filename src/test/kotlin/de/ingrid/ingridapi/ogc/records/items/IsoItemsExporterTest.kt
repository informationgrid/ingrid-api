package de.ingrid.ingridapi.ogc.records.items

import org.junit.Test
import kotlin.test.assertFalse

class IsoItemsExporterTest {
    @Test
    fun stripsXmlDeclarationFromCollectionItems() {
        val iso = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><gmd:MD_Metadata/>"
        val result = IsoItemsExporter().stripXmlDeclaration(iso)

        assertFalse(result.contains("<?xml"), "Collection item should not include XML declaration")
    }
}
