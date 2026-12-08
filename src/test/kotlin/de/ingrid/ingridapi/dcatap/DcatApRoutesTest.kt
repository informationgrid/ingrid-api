package de.ingrid.ingridapi.dcatap

import com.jillesvangurp.ktsearch.SearchResponse
import de.ingrid.ingridapi.core.services.ElasticsearchService
import de.ingrid.ingridapi.dcatap.services.DcatApService
import de.ingrid.ingridapi.plugins.configureSerialization
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val searchResponseJson =
    Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

class DcatApRoutesTest {
    @Test
    fun queryFiltersGeneratedRdfAndIsPreservedInHydraPaging() =
        testApplication {
            environment {
                config = MapApplicationConfig("ktor.dcat.basequery" to "catalog:published")
            }
            val esService = mockk<ElasticsearchService>(relaxed = true)
            coEvery {
                esService.getActiveIndexDocuments(any(), any(), any())
            } returns
                searchResponse(
                    TestHit(
                        index = "active-index",
                        id = "dataset-1",
                        source =
                            JsonObject(
                                mapOf(
                                    "title" to JsonPrimitive("Generated title"),
                                    "rdf" to JsonPrimitive("<rdf:RDF><dct:title>Stored title</dct:title></rdf:RDF>"),
                                ),
                            ),
                    ),
                )
            coEvery { esService.getActiveCatalogs() } returns listOf(activeCatalog("active-index", "catalog-id"))

            application { configureTestDcatAp(esService) }

            val response = client.get("/dcat-ap/search?query=title%3AGenerated")
            val body = response.bodyAsText()
            assertEquals(HttpStatusCode.OK, response.status, body)
            assertTrue(body.contains("<dct:title>Generated title</dct:title>"), body)
            assertFalse(body.contains("Stored title"), body)
            assertTrue(body.contains("hydra:PagedCollection"), body)
            assertTrue(body.contains("/dcat-ap/search?query=title%3AGenerated&amp;limit=10&amp;offset=0"), body)
            assertFalse(body.contains("f=geodcat"), body)
            coVerify { esService.getActiveIndexDocuments(10, 0, "(catalog:published) AND (title:Generated)") }
        }

    @Test
    fun blankBaseQueryPassesOnlyRequestQuery() =
        testApplication {
            environment {
                config = MapApplicationConfig("ktor.dcat.basequery" to "  ")
            }
            val esService = mockk<ElasticsearchService>(relaxed = true)
            coEvery {
                esService.getActiveIndexDocuments(any(), any(), any())
            } returns
                searchResponse(
                    TestHit(
                        index = "active-index",
                        id = "dataset-1",
                        source = JsonObject(mapOf("title" to JsonPrimitive("Filtered title"))),
                    ),
                )
            coEvery { esService.getActiveCatalogs() } returns listOf(activeCatalog("active-index", "catalog-id"))

            application { configureTestDcatAp(esService) }

            val response = client.get("/dcat-ap/search?query=title%3AFiltered")
            val body = response.bodyAsText()
            assertEquals(HttpStatusCode.OK, response.status, body)
            assertTrue(body.contains("<dct:title>Filtered title</dct:title>"), body)
            assertTrue(body.contains("hydra:PagedCollection"), body)
            coVerify { esService.getActiveIndexDocuments(10, 0, "title:Filtered") }
        }

    @Test
    fun baseQueryIsUsedWhenRequestQueryIsMissing() =
        testApplication {
            environment {
                config = MapApplicationConfig("ktor.dcat.basequery" to "catalog:published")
            }
            val esService = mockk<ElasticsearchService>(relaxed = true)
            coEvery { esService.getActiveIndexDocuments(any(), any(), any()) } returns searchResponse()
            coEvery { esService.getActiveCatalogs() } returns emptyList()

            application { configureTestDcatAp(esService) }

            val response = client.get("/dcat-ap/search")
            assertEquals(HttpStatusCode.OK, response.status)
            coVerify { esService.getActiveIndexDocuments(10, 0, "catalog:published") }
        }

    @Test
    fun hitWithoutCatalogMappingUsesItsIndexAsCatalogId() =
        testApplication {
            val esService = mockk<ElasticsearchService>(relaxed = true)
            coEvery {
                esService.getActiveIndexDocuments(any(), any(), any())
            } returns
                searchResponse(
                    TestHit(
                        index = "backing-index",
                        id = "dataset-1",
                        source = JsonObject(mapOf("title" to JsonPrimitive("Fallback title"))),
                    ),
                )
            coEvery { esService.getActiveCatalogs() } returns listOf(activeCatalog("index-alias", "catalog-id"))

            application { configureTestDcatAp(esService) }

            val response = client.get("/dcat-ap/search")
            val body = response.bodyAsText()
            assertEquals(HttpStatusCode.OK, response.status, body)
            assertTrue(body.contains("/ogc/records/collections/backing-index/items/dataset-1"), body)
        }

    @Test
    fun invalidParameterReturnsBadRequest() =
        testApplication {
            val esService = mockk<ElasticsearchService>(relaxed = true)
            application { configureTestDcatAp(esService) }

            val invalidIntegerResponse = client.get("/dcat-ap/search?limit=invalid")
            val unknownParameterResponse = client.get("/dcat-ap/search?unexpected=value")
            assertEquals(HttpStatusCode.BadRequest, invalidIntegerResponse.status)
            assertEquals(HttpStatusCode.BadRequest, unknownParameterResponse.status)
            coVerify(exactly = 0) { esService.getActiveIndexDocuments(any(), any(), any()) }
        }

    @Test
    fun noActiveIndicesReturnsEmptyPagedCollection() =
        testApplication {
            val esService = mockk<ElasticsearchService>(relaxed = true)
            coEvery { esService.getActiveIndexDocuments(any(), any(), any()) } returns null
            coEvery { esService.getActiveCatalogs() } returns emptyList()

            application { configureTestDcatAp(esService) }

            val response = client.get("/dcat-ap/search")
            val body = response.bodyAsText()
            assertEquals(HttpStatusCode.OK, response.status, body)
            assertTrue(body.contains("hydra:PagedCollection"), body)
            assertTrue(body.contains(">0</hydra:totalItems>"), body)
            coVerify { esService.getActiveIndexDocuments(10, 0, null) }
        }

    private fun Application.configureTestDcatAp(esService: ElasticsearchService) {
        configureSerialization()
        dependencies {
            provide<DcatApService> { DcatApService(esService) }
        }
        configureDcatApRouting()
    }

    private fun activeCatalog(
        index: String,
        catalogId: String,
    ) = JsonObject(
        mapOf(
            "linkedIndex" to JsonPrimitive(index),
            "plugId" to JsonPrimitive(catalogId),
        ),
    )

    private fun searchResponse(vararg hits: TestHit): SearchResponse {
        val hitJson =
            hits
                .mapIndexed { index, hit ->
                    """
                    {
                      "_index": "${hit.index}",
                      "_id": "${hit.id}",
                      "_score": 1.0,
                      "_source": ${hit.source},
                      "fields": {},
                      "sort": [],
                      "inner_hits": {},
                      "highlight": {},
                      "_seq_no": ${index + 1},
                      "_primary_term": 1,
                      "_version": 1,
                      "_explanation": {},
                      "matched_queries": []
                    }
                    """.trimIndent()
                }.joinToString(",")
        val responseJson =
            """
            {
              "took": 1,
              "timed_out": false,
              "_shards": { "total": 1, "successful": 1, "skipped": 0, "failed": 0 },
              "hits": {
                "total": { "value": ${hits.size}, "relation": "eq" },
                "max_score": 1.0,
                "hits": [$hitJson]
              },
              "aggregations": {},
              "_scroll_id": "",
              "pit_id": "",
              "point_in_time_id": "",
              "suggest": {}
            }
            """.trimIndent()
        return searchResponseJson.decodeFromString(responseJson)
    }

    private data class TestHit(
        val index: String,
        val id: String,
        val source: JsonObject,
    )
}
