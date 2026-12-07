package de.ingrid.ingridapi.portal.services

import de.ingrid.ingridapi.core.services.SearchResult
import de.ingrid.ingridapi.core.services.flattenKeys
import de.ingrid.ingridapi.portal.model.Catalog
import de.ingrid.ingridapi.portal.model.CatalogsResult
import de.ingrid.ingridapi.portal.model.HitSource
import de.ingrid.ingridapi.portal.model.JsonResponse
import de.ingrid.ingridapi.portal.model.ResponseHierarchy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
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

    @OptIn(ExperimentalSerializationApi::class)
    fun convertCatalogHierarchyResponse(response: SearchResult): List<ResponseHierarchy> {
        val json = Json { ignoreUnknownKeys = true }
        return response.hits.map {
            val source = it.jsonObject["_source"]!!.jsonObject.flattenKeys()
            val hit = json.decodeFromJsonElement<HitSource>(source)
            val hasChildren = determineHasChildren(hit, source)
            val isAddress = hit.getDatatype().any { datatype -> datatype == "address" }
            ResponseHierarchy(
                it.jsonObject["_id"]?.jsonPrimitive?.content ?: "?",
                hit.getTitle(),
                (if (isAddress) hit.getAddressTypeDatatype() else hit.docType) ?: "?",
                hasChildren,
                isAddress,
            )
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun determineHasChildren(
        hit: HitSource,
        it: JsonElement,
    ): Boolean {
        val hasObjectChildren = countItemsPrimitiveOrArray(it, "children.object_node.obj_uuid") > 0
        val hasAddressChildren = countItemsPrimitiveOrArray(it, "children.address_node.addr_uuid") > 0

        return hit.isFolder ?: false ||
            hasObjectChildren ||
            hasAddressChildren
    }

    private fun countItemsPrimitiveOrArray(
        json: JsonElement,
        field: String,
    ): Int {
        val element: JsonElement = json.jsonObject[field] ?: return 0
        return if (element is JsonArray) {
            element.jsonArray.size
        } else if (element.jsonPrimitive.content.isNotEmpty()) {
            1
        } else {
            0
        }
    }
}
