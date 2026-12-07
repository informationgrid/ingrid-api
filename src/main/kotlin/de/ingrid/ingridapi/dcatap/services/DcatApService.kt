package de.ingrid.ingridapi.dcatap.services

import com.jillesvangurp.ktsearch.SearchResponse
import de.ingrid.ingridapi.core.services.ElasticsearchService
import kotlinx.serialization.json.jsonPrimitive

class DcatApService(
    private val elasticsearchService: ElasticsearchService,
) {
    suspend fun getRecords(
        limit: Int,
        offset: Int,
        baseQuery: String? = null,
        query: String? = null,
    ): SearchResponse? =
        elasticsearchService.getActiveIndexDocuments(
            size = limit,
            from = offset,
            searchQuery = combineQueries(baseQuery, query),
        )

    suspend fun getCatalogIdsByIndex(): Map<String, String> =
        elasticsearchService
            .getActiveCatalogs()
            .mapNotNull { catalog ->
                val index = catalog["linkedIndex"]?.jsonPrimitive?.content
                val catalogId = catalog["plugId"]?.jsonPrimitive?.content
                if (index == null || catalogId == null) null else index to catalogId
            }.toMap()

    private fun combineQueries(
        baseQuery: String?,
        query: String?,
    ): String? {
        val base = baseQuery?.takeIf { it.isNotBlank() }?.trim()
        val request = query?.takeIf { it.isNotBlank() }?.trim()
        return when {
            base != null && request != null -> "($base) AND ($request)"
            base != null -> base
            else -> request
        }
    }
}
