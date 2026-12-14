package de.ingrid.ingridapi.dcatap

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Ensures the "dcat-ap" section provides its Swagger UI at '/dcat-ap' (as linked from the index page)
 * and its OpenAPI specification at '/dcat-ap/api.json'.
 */
class DcatApSwaggerTest {
    @Test
    fun testSwaggerUi() =
        testApplication {
            application { configureDcatApRouting() }

            client.get("/dcat-ap").apply {
                assertEquals(HttpStatusCode.OK, status)
                assertContains(bodyAsText(), "<title>Swagger UI</title>")
            }
        }

    @Test
    fun testOpenApiSpec() =
        testApplication {
            application { configureDcatApRouting() }

            client.get("/dcat-ap/api.json").apply {
                assertEquals(HttpStatusCode.OK, status)
                val body = Json.parseToJsonElement(bodyAsText()).jsonObject
                assertEquals("DCAT-AP.de API", body["info"]!!.jsonObject["title"]?.jsonPrimitive?.content)
                val paths = body["paths"]!!.jsonObject.keys
                assertEquals(setOf("/dcat-ap/search"), paths)
                assertTrue(body["paths"]!!.jsonObject["/dcat-ap/search"]!!.jsonObject.containsKey("get"))
            }
        }
}
