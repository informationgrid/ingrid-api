package de.ingrid.ingridapi.atom.service

import de.ingrid.ingridapi.config.AppConfig
import de.ingrid.ingridapi.core.services.ElasticsearchService
import de.ingrid.ingridapi.core.services.IndexDocument
import de.ingrid.ingridapi.opensearch.service.EsQueryBuilder
import de.ingrid.ingridapi.opensearch.service.IngridQueryParser
import io.github.oshai.kotlinlogging.KotlinLogging.logger
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Searches the metadata records for the ATOM Download Service in the Elasticsearch indices of
 * the active catalogs and returns their JSON source fields.
 *
 * This is the migration of the iBus-based search of ingrid-interface-search
 * (`de.ingrid.iface.atomDownloadService.util.IngridQueryProducer`, `de.ingrid.iface.util.IBusHelper`
 * and `de.ingrid.iface.util.IdfUtils`), with the iBus replaced by a direct Elasticsearch search.
 * The legacy InGrid query `ranking:score dataType:dsc_ecs (t01_object.obj_id:"<uuid>" OR
 * t01_object.org_obj_id:"<uuid>")` translates into a search for the document `_id` or the new
 * `id` field. The legacy `ranking:score` and
 * `dataType:dsc_ecs` meta terms have no equivalent in this index and are dropped.
 */
class AtomSearchService(
    private val esService: ElasticsearchService,
    private val config: AppConfig,
) {
    private val log = logger {}

    /** Maximum number of hits fetched for feed lists and coupled-resource lookups. */
    private val maxHits = 1000

    /**
     * Finds the metadata record with the given uuid and returns its JSON fields, or `null` if no
     * record was found.
     */
    suspend fun findDocumentByUuid(uuid: String): IndexDocument? {
        val query =
            buildJsonObject {
                put("from", 0)
                put("size", 10)
                put("query", uuidQuery(listOf(uuid), withQueryExtension = true))
            }
        return indexDocuments(query).firstOrNull()
    }

    /**
     * Finds download service records, optionally restricted by an InGrid query string.
     */
    suspend fun findDownloadServiceDocuments(query: String?): List<IndexDocument> {
        val must =
            buildList {
                // TODO: The new schema has no has_atom_download field; confirm whether document_type
                // alone identifies services that expose an Atom download feed.
                add(matchQuery("ingrid.document_type", "InGridGeoService"))
                if (!query.isNullOrEmpty()) add(parseIngridQuery(query))
                addQueryExtensionTo(this)
            }
        val request =
            buildJsonObject {
                put("from", 0)
                put("size", maxHits)
                put("query", boolQuery(must))
            }
        return indexDocuments(request)
    }

    /**
     * Finds metadata records by their spatial dataset identifier, optionally restricted by CRS
     * and language.
     */
    suspend fun findDatasetDocumentsBySpatialIdentifier(
        code: String?,
        namespace: String?,
        crs: String?,
        language: String?,
    ): List<IndexDocument> {
        if (code.isNullOrEmpty()) return emptyList()
        val identifiers = mutableListOf(code)
        if (!namespace.isNullOrEmpty()) {
            identifiers.add("$namespace/$code")
            identifiers.add("$namespace#$code")
        }

        val must =
            buildList {
                add(identifiersQuery(identifiers))
                if (!crs.isNullOrEmpty()) add(matchQuery("crs", crs))
                if (!language.isNullOrEmpty() && config.atomSupportedLanguages.contains(language)) {
                    add(matchQuery("language", language))
                }
                addQueryExtensionTo(this)
            }
        val request =
            buildJsonObject {
                put("from", 0)
                put("size", maxHits)
                put("query", boolQuery(must))
            }
        return indexDocuments(request)
    }

    /** Finds the metadata records for the given uuids (coupled resources of a service feed). */
    suspend fun findCoupledResourceDocuments(
        uuids: List<String>,
        query: String?,
    ): List<IndexDocument> {
        if (uuids.isEmpty()) return emptyList()
        val must =
            buildList {
                add(uuidQuery(uuids, withQueryExtension = false))
                if (!query.isNullOrEmpty()) add(parseIngridQuery(query))
                addQueryExtensionTo(this)
            }
        val request =
            buildJsonObject {
                put("from", 0)
                put("size", maxHits)
                put("query", boolQuery(must))
            }
        return indexDocuments(request)
    }

    /**
     * Builds the query for a search by uuid(s): the document `_id` or source `id`.
     */
    private fun uuidQuery(
        uuids: List<String>,
        withQueryExtension: Boolean,
    ) = buildJsonObject {
        put(
            "bool",
            buildJsonObject {
                put(
                    "should",
                    buildJsonArray {
                        add(termsQuery("_id", uuids))
                        add(termsQuery("id", uuids))
                    },
                )
                put("minimum_should_match", 1)
            },
        )
    }.let { base ->
        if (withQueryExtension && config.atomQueryExtension.isNotEmpty()) {
            boolQuery(listOf(base, parseIngridQuery(config.atomQueryExtension)))
        } else {
            base
        }
    }

    /** Builds the query for a search by spatial dataset identifier(s). */
    private fun identifiersQuery(identifiers: List<String>): JsonObject =
        buildJsonObject {
            put(
                "bool",
                buildJsonObject {
                    put(
                        "should",
                        buildJsonArray {
                            identifiers.forEach { identifier ->
                                add(matchQuery("ingrid.datasource_identifier", identifier))
                            }
                        },
                    )
                    put("minimum_should_match", 1)
                },
            )
        }

    private fun termsQuery(
        field: String,
        values: List<String>,
    ): JsonObject =
        buildJsonObject {
            put("terms", buildJsonObject { put(field, buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }) })
        }

    private fun matchQuery(
        field: String,
        value: String,
    ): JsonObject =
        buildJsonObject {
            put("match", buildJsonObject { put(field, buildJsonObject { put("query", value) }) })
        }

    private fun boolQuery(must: List<JsonObject>): JsonObject =
        buildJsonObject {
            put(
                "bool",
                buildJsonObject {
                    put("must", buildJsonArray { must.forEach { add(it) } })
                },
            )
        }

    /** Appends the configured query extension (an InGrid query string) as an additional clause. */
    private fun addQueryExtensionTo(must: MutableList<JsonObject>) {
        if (config.atomQueryExtension.isNotEmpty()) {
            must.add(parseIngridQuery(config.atomQueryExtension))
        }
    }

    /**
     * Translates an InGrid query string into an Elasticsearch query, dropping the iBus meta
     * terms (`ranking:score`, `dataType:dsc_ecs`, ...) as done by the OpenSearch interface.
     */
    private fun parseIngridQuery(query: String): JsonObject =
        try {
            EsQueryBuilder.buildQuery(IngridQueryParser.parse(query)) as JsonObject
        } catch (ex: Exception) {
            log.warn { "Ignoring invalid InGrid query string '$query': ${ex.message}" }
            buildJsonObject { put("match_all", buildJsonObject { }) }
        }

    /** Executes the search and wraps each hit's JSON source fields. */
    private suspend fun indexDocuments(query: JsonObject): List<IndexDocument> {
        val result = esService.search(query.toString())
        return result.hits
            .mapNotNull { element ->
                val hit = element as? JsonObject ?: return@mapNotNull null
                val source = hit["_source"] as? JsonObject ?: return@mapNotNull null
                IndexDocument(source)
            }
    }
}
