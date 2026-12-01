package de.ingrid.ingridapi.portal

import de.ingrid.ingridapi.core.services.ElasticsearchService
import de.ingrid.ingridapi.core.services.SearchResult
import de.ingrid.ingridapi.plugins.configureSerialization
import de.ingrid.ingridapi.portal.model.Catalog
import de.ingrid.ingridapi.portal.model.ResponseHierarchy
import de.ingrid.ingridapi.portal.services.CatalogService
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.plugins.di.provide
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockkClass
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoutesKtTest {
    @Ignore
    @Test
    fun testPostPortalSearchEmpty() =
        appWrapper { client, _ ->
            client.post("/portal/search").apply {
                assertEquals(HttpStatusCode.OK, status)
            }
        }

    @Test
    fun testGetPortalCatalogs() =
        appWrapper { client, esMock ->
            coEvery { esMock.search(any()) } returns
                createSearchResult(
                    "[]",
                    """{
  "catalogs": {
    "buckets": [
      {
        "key": "aaa",
        "info": {
          "hits": {
            "hits": [
              {
                "_source": {
                  "metadata": {
                    "datasource": { "name": "ds name" },
                    "partner": "he",
                    "data_type": "www"
                  }
                } } ] } } } ] } }""",
                )

            client.get("portal/catalogs").apply {
                assertEquals(HttpStatusCode.OK, status)
                val catalogs = body<List<Catalog>>()
                assertEquals(1, catalogs.size)
                assertEquals(Catalog("aaa", "ds name", listOf("he"), false, false), catalogs[0])
            }
        }

    @Test
    fun testGetPortalCatalogsIdHierarchyEmpty() =
        appWrapper { client, esMock ->
            coEvery { esMock.search(any()) } returns createSearchResult("[]")
            client.get("/portal/catalogs/test-catalog/hierarchy").apply {
                assertEquals(HttpStatusCode.OK, status)
                assertEquals(emptyList<List<ResponseHierarchy>>(), body())
            }
        }

    @Test
    fun testGetPortalCatalogsIdHierarchyRoot() =
        appWrapper { client, esMock ->
            coEvery { esMock.search(any()) } returns
                createSearchResult(
                    """
                            [
                              {
                                "_index": "xxx",
                                "_type": "folder",
                                "_id": "1",
                                "_source": {
                                  "id": "1",
                                  "title": "doc1",
                                  "ingrid": { "document_type": "InGridGeoDataset" }
                                }
                              }
                            ]
                            """,
                )
            client.get("/portal/catalogs/test-catalog/hierarchy").apply {
                assertEquals(HttpStatusCode.OK, status)
                val result = body<List<ResponseHierarchy>>()
                assertEquals(1, result.size)
                assertEquals(listOf(ResponseHierarchy("1", "doc1", "InGridGeoDataset", false, false)), result)
            }
        }

    @Test
    fun testGetPortalCatalogsIdHierarchyWithChildren() =
        appWrapper { client, esMock ->
            val queries = mutableListOf<String>()
            coEvery { esMock.search(capture(queries)) } returnsMany
                listOf(
                    createSearchResult(
                        """
                        [
                          { "_id": "es-1", "_source": { "id": "parent-1", "title": "Parent", "ingrid": { "document_type": "InGridGeoDataset", "parent_identifier": "root" } } },
                          { "_id": "es-2", "_source": { "id": "leaf-1", "title": "Leaf", "ingrid": { "document_type": "InGridGeoService", "parent_identifier": "root" } } }
                        ]
                        """,
                    ),
                    createSearchResult(
                        "[]",
                        """{ "children": { "buckets": [ { "key": "parent-1", "doc_count": 2 } ] } }""",
                    ),
                )

            client.get("/portal/catalogs/test-catalog/hierarchy?parent=root").apply {
                assertEquals(HttpStatusCode.OK, status)
                assertEquals(
                    listOf(
                        ResponseHierarchy("parent-1", "Parent", "InGridGeoDataset", true, false),
                        ResponseHierarchy("leaf-1", "Leaf", "InGridGeoService", false, false),
                    ),
                    body<List<ResponseHierarchy>>(),
                )
            }
            assertEquals(2, queries.size)
            assertTrue(queries[0].contains("\"ingrid.parent_identifier\": \"root\""))
            assertTrue(queries[1].contains("\"parent-1\",\"leaf-1\""))
        }

    private fun appWrapper(block: suspend ApplicationTestBuilder.(HttpClient, ElasticsearchService) -> Unit) =
        testApplication {
            val esMock = mockkClass(ElasticsearchService::class)
            val client =
                createClient {
                    install(ContentNegotiation) {
                        json()
                    }
                }
            application {
                dependencies.provide<ElasticsearchService> { esMock }
                dependencies.provide(::CatalogService)
                configurePortalRouting()
                configureSerialization()
            }

            block(client, esMock)
        }

    private fun createSearchResult(
        hits: String,
        aggs: String? = null,
    ): SearchResult =
        SearchResult(
            1,
            Json.decodeFromString<JsonArray>(
                hits.trimIndent(),
            ),
            aggs?.let {
                Json.decodeFromString<JsonObject>(
                    aggs.trimIndent(),
                )
            },
        )
}
