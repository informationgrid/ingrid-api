package de.ingrid.ingridapi.core.services

import com.jillesvangurp.ktsearch.KtorRestClient
import com.jillesvangurp.ktsearch.Refresh
import com.jillesvangurp.ktsearch.SearchClient
import com.jillesvangurp.ktsearch.SearchResponse
import com.jillesvangurp.ktsearch.count
import com.jillesvangurp.ktsearch.deleteDocument
import com.jillesvangurp.ktsearch.deleteIndex
import com.jillesvangurp.ktsearch.getAliases
import com.jillesvangurp.ktsearch.getIndex
import com.jillesvangurp.ktsearch.parseHit
import com.jillesvangurp.ktsearch.parseHits
import com.jillesvangurp.ktsearch.search
import com.jillesvangurp.ktsearch.searchHits
import com.jillesvangurp.ktsearch.total
import com.jillesvangurp.ktsearch.updateDocument
import com.jillesvangurp.searchdsls.querydsl.ESQuery
import com.jillesvangurp.searchdsls.querydsl.bool
import com.jillesvangurp.searchdsls.querydsl.matchAll
import com.jillesvangurp.searchdsls.querydsl.term
import de.ingrid.ingridapi.config.AppConfig
import io.github.oshai.kotlinlogging.KotlinLogging.logger
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SearchException(
    message: String,
) : Exception(message)

open class ElasticsearchService(
    config: AppConfig,
) {
    private val log = logger {}
    private val client =
        SearchClient(
            KtorRestClient(
                host = config.elasticHost,
                port = config.elasticPort,
                https = config.elasticHttps,
                user = config.elasticUsername,
                password = config.elasticPassword,
            ),
        )
    open val indexPrefix = config.indexPrefix

    init {
        log.info { "Elastic Host: ${config.elasticHost}:${config.elasticPort}" }
    }

    suspend fun search(rawQuery: String): SearchResult {
        val indices =
            getActiveIndices().joinToString(",").also { log.debug { "Searching in indices: $it" } }
        if (indices.isEmpty()) return SearchResult(0, JsonArray(emptyList()))

        try {
            val response = client.search(indices, rawJson = rawQuery, ignoreUnavailable = true)

            log.debug { "Found ${response.hits?.hits?.size} hits on indices: $indices" }
            return SearchResult(
                response.total,
                Json.encodeToJsonElement(response.hits?.hits ?: emptyList()) as JsonArray,
                response.aggregations,
            )
        } catch (ex: Exception) {
            val message = ex.message
            val reasonString = "\"reason\":"
            val reason =
                if (message != null && message.contains(reasonString)) {
                    message
                        .substringAfter(reasonString)
                        .substringBefore(",")
                        .trim('"', ' ')
                } else {
                    message
                }
            log.error { "Error while searching in indices: $reason" }
            log.debug(ex) { "Full error details" }
            throw SearchException("Error while searching in indices: $reason")
        }
    }

    suspend fun getActiveCatalogs(): List<JsonObject> =
        client
            .search(metaIndexName) {
                query = term("active", "true")
                from = 0
                resultSize = 100
            }.parseHits<JsonObject>()

    suspend fun getIndexDocuments(
        id: String,
        size: Int,
        from: Int,
        bbox: List<Double>? = null,
    ): SearchResponse? {
        val indices = getIndicesForDataSource(id) ?: return null

        return client.search(indices) {
            this.from = from
            this.resultSize = size
            // Only datasets: either isfolder=false or no isfolder field at all
            val notFolder =
                bool {
                    should(
                        term("isfolder", "false"),
                        bool {
                            mustNot(existsQuery("isfolder"))
                        },
                    )
                }
            query =
                if (bbox != null && bbox.size >= 4) {
                    bool {
                        must(
                            matchAll(),
                            notFolder,
                        )
                        filter(
                            geoShapeEnvelope("spatial.geometries", bbox),
                        )
                    }
                } else {
                    notFolder
                }
        }
    }

    suspend fun getActiveIndexDocuments(
        size: Int,
        from: Int,
        searchQuery: String? = null,
    ): SearchResponse? {
        val indices = getActiveIndices().joinToString(",")
        if (indices.isEmpty()) return null

        return client.search(indices, ignoreUnavailable = true) {
            this.from = from
            this.resultSize = size
            val notFolder =
                bool {
                    should(
                        term("isfolder", "false"),
                        bool {
                            mustNot(existsQuery("isfolder"))
                        },
                    )
                }
            query =
                if (searchQuery.isNullOrBlank()) {
                    notFolder
                } else {
                    bool {
                        must(
                            ESQuery("query_string").apply {
                                put("query", searchQuery)
                                put("default_operator", "AND")
                            },
                            notFolder,
                        )
                    }
                }
        }
    }

    private fun existsQuery(field: String): ESQuery = ESQuery("exists").apply {
        put("field", field)
    }

    // Use plain Kotlin maps/lists here: kotlinx JsonElements are not serialized correctly by the JsonDsl.
    // The parent object of the geometry field (e.g. "spatial") is mapped as "nested", so the
    // geo_shape query must be wrapped in a nested query, otherwise it never matches.
    internal fun geoShapeEnvelope(
        field: String,
        bbox: List<Double>,
    ): ESQuery {
        val (minLon, minLat, maxLon, maxLat) = normalizeBbox(bbox)
        val geoShape =
            ESQuery("geo_shape").apply {
                put(
                    field,
                    mapOf(
                        "shape" to
                            mapOf(
                                "type" to "envelope",
                                "coordinates" to
                                    listOf(
                                        listOf(minLon, maxLat),
                                        listOf(maxLon, minLat),
                                    ),
                            ),
                        "relation" to "intersects",
                    ),
                )
            }
        val nestedPath = field.substringBeforeLast('.', "")
        if (nestedPath.isEmpty()) return geoShape
        return ESQuery("nested").apply {
            put("path", nestedPath)
            put("ignore_unmapped", true)
            put("query", geoShape.wrapWithName())
        }
    }

    /**
     * Converts a bbox (minLon,minLat,maxLon,maxLat or minLon,minLat,minZ,maxLon,maxLat,maxZ) into
     * a 2D bbox [minLon, minLat, maxLon, maxLat]. Inverted latitudes are swapped. If both latitudes
     * and longitudes are inverted, the corners were given in reverse order and are swapped. A bbox
     * with only minLon > maxLon is kept as is, since it describes a box crossing the antimeridian.
     */
    internal fun normalizeBbox(bbox: List<Double>): List<Double> {
        val (minLon, minLat, maxLon, maxLat) =
            if (bbox.size >= 6) listOf(bbox[0], bbox[1], bbox[3], bbox[4]) else bbox.take(4)
        if (minLat <= maxLat) return listOf(minLon, minLat, maxLon, maxLat)
        return if (minLon > maxLon) {
            listOf(maxLon, maxLat, minLon, minLat)
        } else {
            listOf(minLon, maxLat, maxLon, minLat)
        }
    }

    suspend fun getIndexDocument(
        id: String,
        recordId: String,
    ): JsonObject? {
        val indices = getIndicesForDataSource(id) ?: return null

        return try {
            client
                .search(indices) {
                    query = term("_id", recordId)
                }.parseHits<JsonObject>()
                .firstOrNull()
        } catch (ex: Exception) {
            log.error { "Error while fetching document $recordId from indices $indices: ${ex.message}" }
            null
        }
    }

    /** Fetch a single document from a specific index by its ID. */
    suspend fun getDocument(
        index: String,
        id: String,
    ): JsonObject? =
        try {
            client
                .search(index) {
                    query = term("_id", id)
                }.parseHits<JsonObject>()
                .firstOrNull()
        } catch (ex: Exception) {
            log.error { "Error while fetching document $id from index $index: ${ex.message}" }
            null
        }

    internal suspend fun getIndicesForDataSource(id: String): String? {
        val filteredCatalogs =
            getActiveCatalogs()
                .filter {
                    it["plugId"]
                        ?.jsonPrimitive
                        ?.content
                        .equals(id, ignoreCase = true)
                }.mapNotNull { it["linkedIndex"]?.jsonPrimitive?.content }
                .filter { indexPrefix.isEmpty() || it.startsWith(indexPrefix) }

        if (filteredCatalogs.isEmpty()) {
            return null
        }
        return filteredCatalogs.joinToString(",").also { log.debug { "Searching in indices: $it" } }
    }

    // TODO: add caching to this function
    internal suspend fun getActiveIndices(): List<String> =
        getActiveCatalogs()
            .mapNotNull { it["linkedIndex"]?.jsonPrimitive?.content }
            .filter { indexPrefix.isEmpty() || it.startsWith(indexPrefix) }

    // ---------------------------------------------------------------------
    // Admin API: index management and ingrid_meta administration
    // ---------------------------------------------------------------------

    /** The name of the meta index that describes all managed iPlug indices. */
    val metaIndexName: String = "ingrid_meta"

    /** All indices on the cluster together with their aliases. */
    suspend fun listIndicesWithAliases(): Map<String, Set<String>> =
        client
            .getAliases()
            .mapValues { it.value.aliases.keys }

    /** Returns mapping and settings for all indices. */
    suspend fun listIndicesConfig(): JsonObject =
        client.getIndex("*")

    /** Number of documents in the given index (or 0 if not available). */
    suspend fun countDocuments(index: String): Long =
        try {
            client.count(target = index).count
        } catch (ex: Exception) {
            log.warn { "Could not count documents for index '$index': ${ex.message}" }
            0L
        }

    /** Delete an index by name. */
    suspend fun deleteIndex(index: String) {
        log.info { "Deleting index '$index'" }
        client.deleteIndex(index)
    }

    /** Delete a document by ID from a specific index. */
    suspend fun deleteDocument(
        index: String,
        id: String,
    ) {
        log.info { "Deleting document '$id' from index '$index'" }
        client.deleteDocument(target = index, id = id, refresh = Refresh.True)
    }

    /**
     * Returns the meta entries from the `ingrid_meta` index together with the document `_id`
     * so that they can be updated individually.
     */
    suspend fun getMetaEntries(): List<IngridMetaEntry> {
        val response =
            try {
                client.search(metaIndexName) {
                    from = 0
                    resultSize = 1000
                }
            } catch (ex: Exception) {
                log.warn { "Could not load '$metaIndexName' entries: ${ex.message}" }
                return emptyList()
            }
        return response.searchHits.map { hit ->
            val source = hit.parseHit<JsonObject>()
            IngridMetaEntry(
                docId = hit.id,
                indexId = source["indexId"]?.jsonPrimitive?.content,
                linkedIndex = source["linkedIndex"]?.jsonPrimitive?.content,
                active = source["active"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false,
                dataSourceName =
                    source["plugdescription"]
                        ?.jsonObject
                        ?.get("dataSourceName")
                        ?.jsonPrimitive
                        ?.content,
                lastIndexed = source["lastIndexed"]?.jsonPrimitive?.content,
            )
        }
    }

    /** Set the `active` flag on an `ingrid_meta` document. */
    suspend fun setMetaActive(
        docId: String,
        active: Boolean,
    ) {
        log.info { "Setting active=$active on ingrid_meta document '$docId'" }
        client.updateDocument(
            target = metaIndexName,
            id = docId,
            docJson = """{"active": $active}""",
            refresh = Refresh.True,
        )
    }
}

/** Represents one document of the `ingrid_meta` index needed by the admin GUI. */
data class IngridMetaEntry(
    val docId: String,
    val indexId: String?,
    val linkedIndex: String?,
    val active: Boolean,
    val dataSourceName: String?,
    val lastIndexed: String? = null,
)

@Serializable
data class SearchResult(
    val totalHits: Long,
    val hits: JsonArray,
    val aggregations: JsonObject? = null,
) {
    fun getAggregationBuckets(agg: String): JsonArray? =
        aggregations
            ?.get(agg)
            ?.jsonObject
            ?.get("buckets")
            ?.jsonArray
}

// @Serializable
// data class SearchResultHits
