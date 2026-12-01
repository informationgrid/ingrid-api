package de.ingrid.ingridapi.atom

import de.ingrid.ingridapi.atom.service.AtomUrlBuilder
import de.ingrid.ingridapi.atom.service.IdfXml
import de.ingrid.ingridapi.atom.service.MimeTypes
import de.ingrid.ingridapi.atom.service.assureDateTime
import de.ingrid.ingridapi.atom.service.extractEpsgCodeNumber
import de.ingrid.ingridapi.core.services.IndexDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AtomServiceTest {
    @Test
    fun testAssureDateTime() {
        assertEquals("2024-02-01T00:00:00Z", assureDateTime("2024-02-01"))
        assertEquals("2024-01-31T12:00:00", assureDateTime("2024-01-31T12:00:00"))
        assertEquals("", assureDateTime(null))
    }

    @Test
    fun testExtractEpsgCodeNumber() {
        assertEquals("25832", extractEpsgCodeNumber("EPSG:25832"))
        assertEquals("25832", extractEpsgCodeNumber("urn:ogc:def:crs:EPSG::25832"))
        assertEquals("4326", extractEpsgCodeNumber("epsg:4326 "))
        assertNull(extractEpsgCodeNumber("no code"))
        assertNull(extractEpsgCodeNumber(null))
    }

    @Test
    fun testMimeTypes() {
        assertEquals("application/atom+xml", MimeTypes.detect("https://example.org/feed.atom"))
        assertEquals("application/xml", MimeTypes.detect("https://example.org/feed.xml"))
        assertEquals("application/zip", MimeTypes.detect("https://example.org/data/dataset-1.zip"))
        assertEquals("application/gml+xml", MimeTypes.detect("https://example.org/data/dataset-1.gml?param=1"))
        assertEquals("application/octet-stream", MimeTypes.detect("https://example.org/data/file.unknownext"))
        assertEquals("application/octet-stream", MimeTypes.detect("https://example.org/data/noextension"))
    }

    @Test
    fun testParseXmlDocumentAndEvaluateXPath() {
        val doc =
            IdfXml.parse(
                """<gmd:MD_Metadata xmlns:gmd="http://www.isotc211.org/2005/gmd" xmlns:gco="http://www.isotc211.org/2005/gco">
                  <gmd:fileIdentifier><gco:CharacterString>service-uuid-1</gco:CharacterString></gmd:fileIdentifier>
                </gmd:MD_Metadata>""",
            )

        assertEquals("service-uuid-1", IdfXml.getString(doc, "//gmd:fileIdentifier/gco:CharacterString"))
        assertTrue(IdfXml.nodeExists(doc, "//gmd:fileIdentifier"))
        assertFalse(IdfXml.nodeExists(doc, "//gmd:doesNotExist"))
    }

    @Test
    fun testIndexDocumentFields() {
        val doc = IndexDocument(AtomTestHelpers.DATASET_SOURCE)

        assertEquals("dataset-uuid-1", doc.id)
        assertEquals("Test Dataset", doc.title)
        assertEquals(listOf(5.5, 49.5, 6.5, 50.5), doc.enclosingBbox())
        assertEquals(1, doc.downloadReferences().size)
        assertEquals("dataset@example.org", doc.contactValue(doc.contact("pointOfContact"), "email"))
    }

    @Test
    fun testUrlBuilder() {
        val urlBuilder = AtomUrlBuilder("http://localhost:8081")
        assertEquals("http://localhost:8081/atom/service/uuid-1", urlBuilder.serviceFeed("uuid-1"))
        assertEquals(
            "http://localhost:8081/atom/service-list?q=wasser",
            urlBuilder.serviceFeedList("wasser"),
        )
        assertEquals("http://localhost:8081/atom/service-list", urlBuilder.serviceFeedList(null))
        assertEquals(
            "http://localhost:8081/atom/dataset/service-1?datasetUuid=dataset-1",
            urlBuilder.datasetFeed("service-1", "dataset-1"),
        )
        assertEquals(
            "http://localhost:8081/atom/get-dataset/service-1" +
                "?spatial_dataset_identifier_code={inspire_dls:spatial_dataset_identifier_code?}" +
                "&spatial_dataset_identifier_namespace={inspire_dls:spatial_dataset_identifier_namespace?}" +
                "&crs={inspire_dls:crs?}" +
                "&language={language?}",
            urlBuilder.getSpatialDataset("service-1"),
        )
        assertEquals(
            "http://localhost:8081/atom/opensearch-description/service-1",
            urlBuilder.opensearchDescription("service-1"),
        )
    }
}
