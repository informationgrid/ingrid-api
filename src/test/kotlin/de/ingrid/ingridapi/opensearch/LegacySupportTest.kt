package de.ingrid.ingridapi.opensearch

import de.ingrid.ingridapi.opensearch.service.LegacyConfig
import de.ingrid.ingridapi.opensearch.service.LegacyParams
import de.ingrid.ingridapi.opensearch.service.LegacySupport
import de.ingrid.ingridapi.opensearch.service.OpenSearchHit
import de.ingrid.ingridapi.opensearch.service.OpenSearchParams
import de.ingrid.ingridapi.opensearch.service.OpenSearchResult
import de.ingrid.ingridapi.opensearch.service.RssRenderer
import io.ktor.http.Parameters
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class LegacySupportTest {
    @Test
    fun testLegacyParametersAreParsedTolerantly() {
        val params =
            Parameters.build {
                append("georss", "1")
                append("ingrid", "true")
                append("detail", "1")
                append("xml", "0")
                append("t", "-12")
                append("docid", "doc-id")
                append("docuuid", "doc-uuid")
                append("altdocid", "alt-id")
                append("plugid", "plug-id")
            }

        assertEquals(
            LegacyParams(
                georss = true,
                detail = true,
                docId = "doc-id",
                docUuid = "doc-uuid",
                altDocId = "alt-id",
                plugId = "plug-id",
            ),
            LegacySupport.parse(params),
        )
    }

    @Test
    fun testLegacyTimeoutIsCappedAndOmittedWhenUnset() {
        val query = buildJsonObject { put("size", 10) }

        assertEquals(
            "60000ms",
            LegacySupport.applyTimeout(query, LegacyParams(timeoutMs = 70_000)).let {
                (it as kotlinx.serialization.json.JsonObject)["timeout"]!!.let { value ->
                    (value as JsonPrimitive).content
                }
            },
        )
        assertEquals(query, LegacySupport.applyTimeout(query, LegacyParams()))
    }

    @Test
    fun testGeoRssNamespaceAndTolerantBoundingBoxes() {
        val hit =
            testHit(
                buildJsonObject {
                    put(
                        "x1",
                        buildJsonArray {
                            add(JsonPrimitive(1))
                            add(JsonPrimitive(0))
                            add(JsonPrimitive("invalid"))
                        },
                    )
                    put(
                        "y1",
                        buildJsonArray {
                            add(JsonPrimitive(2))
                            add(JsonPrimitive(0))
                            add(JsonPrimitive(3))
                        },
                    )
                    put(
                        "x2",
                        buildJsonArray {
                            add(JsonPrimitive(4))
                            add(JsonPrimitive(0))
                            add(JsonPrimitive(4))
                        },
                    )
                    put(
                        "y2",
                        buildJsonArray {
                            add(JsonPrimitive(5))
                            add(JsonPrimitive(0))
                            add(JsonPrimitive(5))
                        },
                    )
                    put("location", "Town & District")
                },
            )
        val sb = StringBuilder()

        LegacySupport.renderGeoRss(hit, sb)

        assertEquals(
            " xmlns:georss=\"http://www.georss.org/georss\"",
            LegacySupport.namespaceDeclarations(LegacyParams(georss = true)),
        )
        assertEquals("", LegacySupport.namespaceDeclarations(LegacyParams()))
        assertContains(sb.toString(), "<georss:box>1 2 4 5</georss:box>")
        assertContains(sb.toString(), "<georss:featurename>Town &amp; District</georss:featurename>")
        assertFalse(sb.contains("<georss:box>0.0"))
        assertFalse(sb.contains("invalid"))
    }

    @Test
    fun testIngridElementsIncludeMetadataLinksAndIdfDetails() {
        val hit =
            testHit(
                buildJsonObject {
                    put("docid", "legacy-doc")
                    put("altdocid", "alternate-doc")
                    put("provider", "provider-id")
                    put("provider_name", "Provider")
                    put("partner", "partner-id")
                    put("partner_name", "Partner")
                    put("udk_class", "udk-class")
                    put("udk_addr_class", "address-class")
                    put(
                        "capabilities_url",
                        buildJsonArray {
                            add(JsonPrimitive(""))
                            add(JsonPrimitive("https://example.test/wms"))
                        },
                    )
                    put(
                        "t01_object",
                        buildJsonObject {
                            put("t1", "20200101")
                            put("t2", "99999999")
                        },
                    )
                    put(
                        "idf",
                        "<?xml version=\"1.0\"?><idf:metadata xmlns:idf=\"urn:test\"><idf:title>Metadata</idf:title></idf:metadata>",
                    )
                },
            )
        val sb = StringBuilder()

        LegacySupport.renderIngridElements(
            hit = hit,
            plugId = "plug-1",
            params = LegacyParams(ingrid = true, detail = true),
            config = LegacyConfig("https://metadata.test/{uuid}"),
            sb = sb,
        )

        val rendered = sb.toString()
        assertContains(rendered, "<ingrid:plugid>plug-1</ingrid:plugid>")
        assertContains(rendered, "<ingrid:docid>legacy-doc</ingrid:docid>")
        assertContains(rendered, "<ingrid:altdocid>alternate-doc</ingrid:altdocid>")
        assertContains(rendered, "<ingrid:provider>provider-id</ingrid:provider>")
        assertContains(rendered, "<ingrid:providerName>Provider</ingrid:providerName>")
        assertContains(rendered, "<ingrid:partner>partner-id</ingrid:partner>")
        assertContains(rendered, "<ingrid:partnerName>Partner</ingrid:partnerName>")
        assertContains(rendered, "<ingrid:udk-class>udk-class</ingrid:udk-class>")
        assertContains(rendered, "<ingrid:udk-addr-class>address-class</ingrid:udk-addr-class>")
        assertContains(rendered, "<ingrid:wms-url>https://example.test/wms</ingrid:wms-url>")
        assertContains(rendered, "<ingrid:iso-xml-url>https://metadata.test/record-1</ingrid:iso-xml-url>")
        assertContains(rendered, "<ingrid:timeReference>20200101</ingrid:timeReference>")
        assertContains(rendered, "<ingrid:details><idf:metadata")
        assertFalse(rendered.contains("<?xml"))
        assertFalse(rendered.contains("99999999"))
    }

    @Test
    fun testInvalidIdfIsSkippedAndXmlModeOmitsDetails() {
        val hit = testHit(buildJsonObject { put("idf", "not xml") })
        val invalidIdf = StringBuilder()
        val xmlMode = StringBuilder()
        val detailsOnly = StringBuilder()

        LegacySupport.renderIngridElements(
            hit,
            null,
            LegacyParams(ingrid = true, detail = true),
            LegacyConfig(),
            invalidIdf,
        )
        LegacySupport.renderIngridElements(
            hit,
            null,
            LegacyParams(ingrid = true, detail = true, xml = true),
            LegacyConfig(),
            xmlMode,
        )
        LegacySupport.renderIngridElements(
            testHit(buildJsonObject { put("idf", "<metadata>details</metadata>") }),
            null,
            LegacyParams(detail = true),
            LegacyConfig(),
            detailsOnly,
        )

        assertFalse(invalidIdf.contains("<ingrid:details>"))
        assertFalse(xmlMode.contains("<ingrid:details>"))
        assertContains(detailsOnly.toString(), "<ingrid:details><metadata>details</metadata></ingrid:details>")
    }

    @Test
    fun testXmlModeBuildsLegacyQueryItemLink() {
        assertNull(LegacySupport.itemLink(LegacyParams(), "https://example.test", "record-1", "plug-1"))
        assertEquals(
            "https://example.test/context/opensearch/query?q=t01_object.obj_id%3Arecord-1+iplugs%3A%22plug-1%22+ranking%3Ascore&docuuid=record-1",
            LegacySupport.itemLink(
                LegacyParams(xml = true),
                "https://example.test/context/",
                "record-1",
                "plug-1",
            ),
        )
    }

    @Test
    fun testRendererWiresLegacyNamespacesAndItemFields() {
        val hit =
            testHit(
                buildJsonObject {
                    put("title", "Record")
                    put("docid", "legacy-doc")
                    put("x1", "1")
                    put("y1", "2")
                    put("x2", "3")
                    put("y2", "4")
                    put("location", "Town")
                },
            )
        val rendered =
            RssRenderer.render(
                params =
                    OpenSearchParams(
                        query = "town",
                        page = 1,
                        hitsPerPage = 10,
                        legacy = LegacyParams(georss = true, ingrid = true, xml = true),
                    ),
                result = OpenSearchResult(1, listOf(hit), emptyMap(), mapOf("test-index" to "plug-1")),
                baseUrl = "https://example.test/context",
                selfUrl = "https://example.test/opensearch/query?q=town",
                channelDescription = "Search results",
                detailsUrlTemplate = "",
            )

        assertContains(rendered, "xmlns:georss=\"http://www.georss.org/georss\"")
        assertContains(rendered, "<georss:box>1 2 3 4</georss:box>")
        assertContains(rendered, "<ingrid:plugid>plug-1</ingrid:plugid>")
        assertContains(
            rendered,
            "https://example.test/context/opensearch/query?q=t01_object.obj_id%3Arecord-1+iplugs%3A%22plug-1%22+ranking%3Ascore&amp;docuuid=record-1</link>",
        )
    }

    private fun testHit(source: kotlinx.serialization.json.JsonObject): OpenSearchHit =
        OpenSearchHit(id = "record-1", index = "test-index", score = 1.0, source = source)
}
