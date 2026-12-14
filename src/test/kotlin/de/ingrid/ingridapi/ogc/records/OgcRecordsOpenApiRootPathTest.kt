package de.ingrid.ingridapi.ogc.records

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ExperimentalKtorApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OgcRecordsOpenApiRootPathTest {
    @Test
    @OptIn(ExperimentalKtorApi::class)
    fun openApiSpecIncludesOperationsWhenRunningUnderRootPath() =
        testApplication {
            environment {
                config = MapApplicationConfig("ktor.deployment.rootPath" to "/ingrid-api")
            }
            application {
                configureOgcRecordsRouting()
                routing {
                    route("ingrid-api/ogc/records") {
                        get("root-path-probe") {}.describe {
                            description = "A root-path-prefixed operation for route-source testing."
                        }
                    }
                }
            }

            val response = client.get("/ogc/records/api")

            assertEquals(HttpStatusCode.OK, response.status)
            val document = Json.parseToJsonElement(response.bodyAsText()).jsonObject
            val paths = assertNotNull(document["paths"]).jsonObject
            assertTrue(paths.isNotEmpty(), "OpenAPI specification must contain operations")
            assertTrue("/ogc/records/conformance" in paths, "spec must contain /ogc/records/conformance")
            assertTrue("/ogc/records/root-path-probe" in paths, "spec must normalize root-prefixed routes")
            assertEquals(
                "/ingrid-api",
                assertNotNull(document["servers"]).jsonArray.single().jsonObject["url"]?.jsonPrimitive?.content,
            )
        }
}