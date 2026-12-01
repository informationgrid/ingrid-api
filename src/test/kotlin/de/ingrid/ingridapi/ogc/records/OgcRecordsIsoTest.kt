package de.ingrid.ingridapi.ogc.records

import de.ingrid.ingridapi.core.services.ElasticsearchService
import de.ingrid.ingridapi.ogc.records.services.RecordsService
import de.ingrid.ingridapi.plugins.configureSerialization
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OgcRecordsIsoTest {
    @Test
    fun testGetRecordIso() =
        testApplication {
            val client =
                createClient {
                    install(ContentNegotiation) {
                        json()
                    }
                }

            val esService = mockk<ElasticsearchService>(relaxed = true)

            application {
                configureSerialization()
                dependencies {
                    provide<ElasticsearchService> { esService }
                    provide<RecordsService> { RecordsService(esService) }
                }
                configureOgcRecordsRouting()
            }

            coEvery { esService.getIndexDocument("test-collection", "record-1") } returns
                isoRecord("""<gmd:MD_Metadata xmlns:gmd="http://www.isotc211.org/2005/gmd" uuid="test-uuid"/>""")
            coEvery { esService.getIndexDocument("test-collection", "non-existent") } returns null

//            println(esService.getIndexDocument("test-collection", "record-1"))
            // Test successful getRecord
            client.get("/ogc/records/collections/test-collection/items/record-1?format=iso").apply {
                assertEquals(HttpStatusCode.OK, status)
            }

            // Test 404 for non-existent record
            client.get("/ogc/records/collections/test-collection/items/non-existent?format=iso").apply {
                assertEquals(HttpStatusCode.NotFound, status)
            }

            // Test ISO format from the stored ISO export
            val isoXml =
                """
                <gmd:MD_Metadata xmlns:gmd="http://www.isotc211.org/2005/gmd" uuid="test-uuid">
                    <gmd:contact/>
                </gmd:MD_Metadata>
                """.trimIndent()

            coEvery {
                esService.getIndexDocument(
                    "test-collection",
                    "record-iso",
                )
            } returns isoRecord(isoXml)
            coEvery { esService.getIndexDocument("test-collection", "record-without-iso") } returns
                JsonObject(mapOf("title" to JsonPrimitive("No ISO")))

            client.get("/ogc/records/collections/test-collection/items/record-iso?format=iso").apply {
                assertEquals(HttpStatusCode.OK, status)
                val body = bodyAsText()
                assertTrue(body.contains("<gmd:MD_Metadata"))
                assertTrue(body.contains("uuid=\"test-uuid\""))
            }

            // Test 404 for a record without ISO export
            client.get("/ogc/records/collections/test-collection/items/record-without-iso?format=iso").apply {
                assertEquals(HttpStatusCode.NotFound, status)
            }
        }

    private fun isoRecord(iso: String) = JsonObject(mapOf("exports" to JsonObject(mapOf("iso" to JsonPrimitive(iso)))))
}
