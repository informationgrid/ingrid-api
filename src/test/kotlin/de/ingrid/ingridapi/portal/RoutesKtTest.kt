package de.ingrid.ingridapi.portal

import de.ingrid.ingridapi.core.services.ElasticsearchService
import de.ingrid.ingridapi.core.services.SearchException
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
import io.mockk.coVerify
import io.mockk.mockkClass
import io.mockk.slot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
                  "dataSourceName": "ds name",
                  "partner": [
                    "he"
                  ],
                  "datatype": [
                    "www"
                  ]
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
    fun testGetPortalCatalogsWithNestedCollectionName() =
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
                  "collection": { "name": "nested name" },
                  "partner": ["he"],
                  "datatype": ["www"]
                }
              }
            ]
          }
        }
      }
    ]
  }
}""",
                )

            client.get("portal/catalogs").apply {
                assertEquals(HttpStatusCode.OK, status)
                val catalogs = body<List<Catalog>>()
                assertEquals(1, catalogs.size)
                assertEquals(Catalog("aaa", "nested name", listOf("he"), false, false), catalogs[0])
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
                                  "title": "doc1",
                                  "t01_object.obj_class": "0",
                                  "isfolder": "false"
                                }
                              }
                            ]
                            """,
                )
            client.get("/portal/catalogs/test-catalog/hierarchy").apply {
                assertEquals(HttpStatusCode.OK, status)
                val result = body<List<ResponseHierarchy>>()
                assertEquals(1, result.size)
                assertEquals(listOf(ResponseHierarchy("1", "doc1", "0", false, false)), result)
            }
        }

    @Test
    fun testGetPortalCatalogsIdHierarchyWithNestedFields() =
        appWrapper { client, esMock ->
            coEvery { esMock.search(any()) } returns
                createSearchResult(
                    """
                            [
                              {
                                "_id": "1",
                                "_source": {
                                  "title": "doc1",
                                  "t01_object": { "obj_class": "0" },
                                  "isfolder": "false"
                                }
                              }
                            ]
                            """,
                )
            client.get("/portal/catalogs/test-catalog/hierarchy").apply {
                assertEquals(HttpStatusCode.OK, status)
                assertEquals(
                    listOf(ResponseHierarchy("1", "doc1", "0", false, false)),
                    body<List<ResponseHierarchy>>(),
                )
            }
        }

    @Test
    fun testGetPortalCatalogsIdHierarchyChildrenFromParentReference() =
        appWrapper { client, esMock ->
            val childrenQuery = slot<String>()
            coEvery { esMock.search(any()) } returns
                createSearchResult(
                    """
                    [
                      { "_id": "with-child", "_source": { "title": "a", "t01_object.obj_class": "1", "isfolder": "false" } },
                      { "_id": "with-address-child", "_source": { "title": "b", "t02_address.typ": "0", "datatype": ["address"] } },
                      { "_id": "no-child", "_source": { "title": "c", "t01_object.obj_class": "1", "isfolder": "false" } }
                    ]
                    """,
                )
            coEvery { esMock.search(match { it.contains("\"aggs\"") }) } answers {
                childrenQuery.captured = firstArg()
                createSearchResult(
                    "[]",
                    """
                    {
                      "$AGG_OBJECT_PARENTS": { "buckets": [ { "key": "with-child", "doc_count": 2 } ] },
                      "$AGG_ADDRESS_PARENTS": { "buckets": [ { "key": "with-address-child", "doc_count": 1 } ] }
                    }
                    """,
                )
            }

            client.get("/portal/catalogs/test-catalog/hierarchy?parent=root").apply {
                assertEquals(HttpStatusCode.OK, status)
                val result = body<List<ResponseHierarchy>>().associate { it.uuid to it.hasChildren }
                assertEquals(
                    mapOf("with-child" to true, "with-address-child" to true, "no-child" to false),
                    result,
                )
            }

            val query = Json.parseToJsonElement(childrenQuery.captured).jsonObject
            val include =
                query["aggs"]!!
                    .jsonObject[AGG_OBJECT_PARENTS]!!
                    .jsonObject["terms"]!!
                    .jsonObject["include"]!!
                    .jsonArray
                    .map { it.jsonPrimitive.content }
            assertEquals(listOf("with-child", "with-address-child", "no-child"), include)
            assertTrue(childrenQuery.captured.contains("\"test-catalog\""))
        }

    @Test
    fun testGetPortalCatalogsIdHierarchyFailingChildrenQueryFallsBack() =
        appWrapper { client, esMock ->
            coEvery { esMock.search(any()) } returns
                createSearchResult(
                    """
                    [
                      { "_id": "doc", "_source": { "title": "a", "t01_object.obj_class": "1", "isfolder": "false" } },
                      { "_id": "folder", "_source": { "title": "b", "t01_object.obj_class": "1000", "isfolder": "true" } }
                    ]
                    """,
                )
            coEvery { esMock.search(match { it.contains("\"aggs\"") }) } throws
                SearchException("Error while searching in indices: Fielddata is disabled on [parent.object_node.obj_uuid]")

            client.get("/portal/catalogs/test-catalog/hierarchy").apply {
                assertEquals(HttpStatusCode.OK, status)
                assertEquals(
                    mapOf("doc" to false, "folder" to true),
                    body<List<ResponseHierarchy>>().associate { it.uuid to it.hasChildren },
                )
            }
        }

    @Test
    fun testGetPortalCatalogsIdHierarchyEmptySkipsChildrenQuery() =
        appWrapper { client, esMock ->
            coEvery { esMock.search(any()) } returns createSearchResult("[]")
            client.get("/portal/catalogs/test-catalog/hierarchy?parent=root").apply {
                assertEquals(HttpStatusCode.OK, status)
            }
            coVerify(exactly = 1) { esMock.search(any()) }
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
