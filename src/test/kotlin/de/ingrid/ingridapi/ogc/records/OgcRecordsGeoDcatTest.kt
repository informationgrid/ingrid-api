package de.ingrid.ingridapi.ogc.records

import com.jillesvangurp.ktsearch.SearchResponse
import de.ingrid.ingridapi.core.services.ElasticsearchService
import de.ingrid.ingridapi.ogc.records.services.RecordsService
import de.ingrid.ingridapi.plugins.configureSerialization
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.apache.jena.rdf.model.ModelFactory
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OgcRecordsGeoDcatTest {
    @Test
    fun testGetRecordGeoDcat() =
        testApplication {
            val esService = mockk<ElasticsearchService>(relaxed = true)

            application {
                configureSerialization()
                dependencies {
                    provide<ElasticsearchService> { esService }
                    provide<RecordsService> { RecordsService(esService) }
                }
                configureOgcRecordsRouting()
            }

            val recordJson =
                JsonObject(
                    mapOf(
                        "title" to JsonPrimitive("Test Title"),
                        "description" to JsonPrimitive("Test Description"),
                        "id" to JsonPrimitive("test-uuid-123"),
                        "metadata" to
                            JsonObject(
                                mapOf(
                                    "created" to JsonPrimitive("2023-01-01"),
                                    "modified" to JsonPrimitive("2023-06-23"),
                                ),
                            ),
                    ),
                )
            val storedRdf =
                "\n<?xml version='1.0' encoding='UTF-8'?>\n" +
                    """<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns:dcat="http://www.w3.org/ns/dcat#" xmlns:dct="http://purl.org/dc/terms/"><dcat:Dataset rdf:about="https://data.example.org/dataset/1"><dct:title>Stored title</dct:title></dcat:Dataset></rdf:RDF>"""

            coEvery { esService.getIndexDocument("test-collection", "record-1") } returns recordJson
            coEvery {
                esService.getIndexDocument("test-collection", "stored-record")
            } returns JsonObject(mapOf("exports" to JsonObject(mapOf("rdf" to JsonPrimitive(storedRdf)))))
            coEvery {
                esService.getIndexDocument("test-collection", "malformed-rdf")
            } returns
                JsonObject(
                    mapOf(
                        "title" to JsonPrimitive("Fallback title"),
                        "exports" to JsonObject(mapOf("rdf" to JsonPrimitive("<rdf:RDF>"))),
                    ),
                )

            client.get("/ogc/records/collections/test-collection/items/record-1?f=geodcat").apply {
                val body = bodyAsText()
                assertEquals(HttpStatusCode.OK, status, "Status should be OK. Body: $body")
                assertTrue(body.contains("xmlns:dcat=\"http://www.w3.org/ns/dcat#\""), "Should contain DCAT namespace")
                assertTrue(body.contains("xmlns:dct=\"http://purl.org/dc/terms/\""), "Should contain DCTerms namespace")
                assertTrue(
                    body.contains(
                        "rdf:about=\"http://localhost/ogc/records/collections/test-collection/items/record-1\"",
                    ),
                    "Should contain about URI",
                )
                assertTrue(body.contains("<dct:title>Test Title</dct:title>"), "Should contain title")
                assertTrue(
                    body.contains("<dct:description>Test Description</dct:description>"),
                    "Should contain description",
                )
                assertTrue(body.contains("<dct:identifier>test-uuid-123</dct:identifier>"), "Should contain identifier")
                assertTrue(
                    body.contains("http://dcat-ap.de/def/contributors/NUMIS"),
                    "Should contain the configured contributor ID",
                )
                assertTrue(body.contains("MU_Niedersachsen"), "Should contain the configured catalog publisher")
                assertTrue(!body.contains("hydra:"), "Single-item output should not contain Hydra paging metadata")
                assertTrue(body.contains("<dct:title>NUMIS</dct:title>"), "Should contain the configured catalog title")
                assertTrue(
                    body.contains("https://numis.niedersachsen.de"),
                    "Should contain the configured publisher URL",
                )
                assertTrue(
                    body.contains("Das niedersächsiche Umweltportal"),
                    "Should contain the configured catalog description",
                )
//                assertTrue(body.contains("<dct:issued>2023-01-01</dct:issued>"), "Should contain issued date")
                assertTrue(
                    body.contains("rdf:datatype=\"http://www.w3.org/2001/XMLSchema#date\""),
                    "Should contain the date datatype",
                )
                assertTrue(body.contains("2023-06-23</dct:modified>"), "Should contain the modified date")
            }

            val storedResponse = client.get("/ogc/records/collections/test-collection/items/stored-record?f=geodcat")
            assertEquals(HttpStatusCode.OK, storedResponse.status)
            assertEquals(
                storedRdf.trimStart(),
                storedResponse.bodyAsText(),
                "A valid stored RDF document should be returned after leading whitespace is removed",
            )

            val malformedResponse = client.get("/ogc/records/collections/test-collection/items/malformed-rdf?f=geodcat")
            val malformedBody = malformedResponse.bodyAsText()
            assertEquals(
                HttpStatusCode.OK,
                malformedResponse.status,
                "Malformed stored RDF should fall back to generation",
            )
            assertTrue(malformedBody.contains("<dct:title>Fallback title</dct:title>"))
            assertTrue(
                malformedBody.contains(
                    "rdf:about=\"http://localhost/ogc/records/collections/test-collection/items/malformed-rdf\"",
                ),
            )
        }

    @Test
    fun testGetCollectionGeoDcat() =
        testApplication {
            val esService = mockk<ElasticsearchService>(relaxed = true)

            application {
                configureSerialization()
                dependencies {
                    provide<ElasticsearchService> { esService }
                    provide<RecordsService> { RecordsService(esService) }
                }
                configureOgcRecordsRouting()
            }

            val storedRdf =
                "\n<?xml version='1.0' encoding='UTF-8'?>\n" +
                    """<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns:dcat="http://www.w3.org/ns/dcat#" xmlns:dct="http://purl.org/dc/terms/"><dcat:Dataset rdf:about="https://data.example.org/dataset/1"><dct:title>Stored collection title</dct:title></dcat:Dataset></rdf:RDF>"""
            val mockResponseJson =
                """
                {
                  "took": 1,
                  "timed_out": false,
                  "_shards": { "total": 1, "successful": 1, "skipped": 0, "failed": 0 },
                  "hits": {
                    "total": { "value": 2, "relation": "eq" },
                    "max_score": 1.0,
                    "hits": [
                      {
                        "_index": "test-index",
                        "_id": "record-1",
                        "_score": 1.0,
                        "_source": { "title": "Title 1", "description": "Desc 1", "exports": { "rdf": ${
                    JsonPrimitive(
                        storedRdf,
                    )
                } } },
                        "fields": {},
                        "sort": [],
                        "inner_hits": {},
                        "highlight": {},
                        "_seq_no": 1,
                        "_primary_term": 1,
                        "_version": 1,
                        "_explanation": {},
                        "matched_queries": []
                      },
                      {
                        "_index": "test-index",
                        "_id": "record-2",
                        "_score": 1.0,
                        "_source": { "title": "Title 2", "description": "Desc 2" },
                        "fields": {},
                        "sort": [],
                        "inner_hits": {},
                        "highlight": {},
                        "_seq_no": 2,
                        "_primary_term": 1,
                        "_version": 1,
                        "_explanation": {},
                        "matched_queries": []
                      }
                    ]
                  },
                  "aggregations": {},
                  "_scroll_id": "",
                  "pit_id": "",
                  "point_in_time_id": "",
                  "suggest": {}
                }
                """.trimIndent()
            val json =
                Json {
                    ignoreUnknownKeys = true
                    coerceInputValues = true
                }
            val mockSearchResponse = json.decodeFromString<SearchResponse>(mockResponseJson)

            coEvery { esService.getIndexDocuments("test-collection", any(), any(), any()) } returns mockSearchResponse

            client.get("/ogc/records/collections/test-collection/items?f=geodcat").apply {
                val body = bodyAsText()
                assertEquals(HttpStatusCode.OK, status, "Status should be OK. Body: $body")
                assertTrue(
                    !body.contains("<dct:title>Title 1</dct:title>"),
                    "Stored RDF should take precedence over generated metadata",
                )
                assertTrue(body.contains("<dct:title>Title 2</dct:title>"), "Should contain Title 2")
                assertTrue(
                    body.contains("https://data.example.org/dataset/1"),
                    "Should contain the stored dataset subject and catalog link",
                )
                assertTrue(
                    body.contains("<dct:title>Stored collection title</dct:title>"),
                    "Should contain the stored dataset metadata",
                )
                val rdfModel = ModelFactory.createDefaultModel().read(StringReader(body), "http://localhost", "RDF/XML")
                assertTrue(
                    rdfModel.contains(
                        rdfModel.createResource("http://localhost/ogc/records/collections/test-collection"),
                        rdfModel.createProperty("http://www.w3.org/ns/dcat#dataset"),
                        rdfModel.createResource("https://data.example.org/dataset/1"),
                    ),
                    "The catalog should link to the stored dataset URI",
                )
                assertTrue(
                    body.contains(
                        "rdf:about=\"http://localhost/ogc/records/collections/test-collection/items/record-2\"",
                    ),
                    "Should contain record-2 URI",
                )
                assertTrue(body.contains("hydra:PagedCollection"), "Should contain a Hydra paged collection")
                assertTrue(
                    body.contains(
                        "rdf:about=\"http://localhost/ogc/records/collections/test-collection/items?limit=10&amp;offset=0&amp;f=geodcat\"",
                    ),
                    "Should identify the current collection page",
                )
                assertTrue(
                    body.contains("<hydra:totalItems rdf:datatype=\"http://www.w3.org/2001/XMLSchema#integer\"") &&
                        body.contains(">2</hydra:totalItems>"),
                    "Should contain the total item count as an integer",
                )
                assertTrue(!body.contains("<hydra:nextPage"), "The final page should not have a next link")

                val nextPageBody =
                    client
                        .get("/ogc/records/collections/test-collection/items?f=geodcat&limit=1")
                        .bodyAsText()
                assertTrue(nextPageBody.contains("<hydra:nextPage"), "A next page should be available with limit 1")
                assertTrue(
                    nextPageBody.contains(
                        "rdf:resource=\"http://localhost/ogc/records/collections/test-collection/items?limit=1&amp;offset=1&amp;f=geodcat\"",
                    ),
                    "The next page link should point to offset 1",
                )
            }
        }
}
