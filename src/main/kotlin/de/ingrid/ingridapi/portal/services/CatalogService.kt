package de.ingrid.ingridapi.portal.services

import de.ingrid.ingridapi.core.services.SearchResult
import de.ingrid.ingridapi.core.services.flattenKeys
import de.ingrid.ingridapi.portal.AGG_ADDRESS_PARENTS
import de.ingrid.ingridapi.portal.AGG_OBJECT_PARENTS
import de.ingrid.ingridapi.portal.model.Catalog
import de.ingrid.ingridapi.portal.model.CatalogsResult
import de.ingrid.ingridapi.portal.model.HitSource
import de.ingrid.ingridapi.portal.model.JsonResponse
import de.ingrid.ingridapi.portal.model.ResponseHierarchy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class CatalogService {
    fun convertCatalogsResponse(response: SearchResult): CatalogsResult {
        val json = Json { ignoreUnknownKeys = true }
        val result =
            response
                .getAggregationBuckets("catalogs")
                ?.mapNotNull { convertToCatalog(json.decodeFromJsonElement<JsonResponse>(it)) } ?: emptyList()

        return CatalogsResult(result.size.toLong(), result)
    }

    private fun convertToCatalog(json: JsonResponse): Catalog {
        val id = json.key
        val source = json.getSource()
        val name = source?.collectionName ?: "???"
        val partner = source?.getPartner() ?: emptyList()
        val isAddress = source?.getDatatype()?.any { it == "address" } ?: false
        val isMetadata = source?.getDatatype()?.any { it == "dsc_ecs" || it == "dsc_ecs_address" } ?: false
        return Catalog(id, name, partner, isAddress, isMetadata)
    }

    /** IDs of the hits of a hierarchy response, used to look up which of them have children. */
    fun getHierarchyHitIds(response: SearchResult): List<String> =
        response.hits.mapNotNull { it.jsonObject["_id"]?.jsonPrimitive?.content }

    /** UUIDs that are referenced as parent by at least one document, from a response of `getHierarchyChildrenQuery`. */
    fun getIdsWithChildren(response: SearchResult): Set<String> =
        listOf(AGG_OBJECT_PARENTS, AGG_ADDRESS_PARENTS)
            .flatMap { response.getAggregationBuckets(it) ?: JsonArray(emptyList()) }
            .mapNotNull { it.jsonObject["key"]?.jsonPrimitive?.content }
            .toSet()

    /**
     * @param idsWithChildren IDs of hits that have children in the index, determined by the children's
     * parent reference (see `getIdsWithChildren`). Folders are always shown as expandable.
     */
    @OptIn(ExperimentalSerializationApi::class)
    fun convertCatalogHierarchyResponse(
        response: SearchResult,
        idsWithChildren: Set<String> = emptySet(),
    ): List<ResponseHierarchy> {
        val json = Json { ignoreUnknownKeys = true }
        return response.hits.map {
            val source = it.jsonObject["_source"]!!.jsonObject.flattenKeys()
            val hit = json.decodeFromJsonElement<HitSource>(source)
            val id = it.jsonObject["_id"]?.jsonPrimitive?.content
            val hasChildren = hit.isFolder == true || id in idsWithChildren
            val isAddress = hit.getDatatype().any { datatype -> datatype == "address" }
            ResponseHierarchy(
                id ?: "?",
                hit.getTitle(),
                (if (isAddress) hit.getAddressTypeDatatype() else hit.docType) ?: "?",
                hasChildren,
                isAddress,
            )
        }
    }
}
