package de.ingrid.ingridapi.portal.services

import de.ingrid.ingridapi.core.services.IndexDocument
import de.ingrid.ingridapi.core.services.SearchResult
import de.ingrid.ingridapi.portal.model.Catalog
import de.ingrid.ingridapi.portal.model.CatalogsResult
import de.ingrid.ingridapi.portal.model.JsonResponse
import de.ingrid.ingridapi.portal.model.ResponseHierarchy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
        // TODO: The new index schema contains no address documents; confirm whether the
        //  isAddress flag can be removed from the portal API.
        val isAddress = false
        // TODO: Confirm which metadata.data_type values mark a metadata catalog (formerly
        //  datatype dsc_ecs/dsc_ecs_address).
        val isMetadata = source?.getDatatype()?.any { it.equals("INGRID", ignoreCase = true) } ?: false
        return Catalog(id, name, partner, isAddress, isMetadata)
    }

    /** Returns the ids of the hierarchy hits, used to look up which of them have children. */
    fun hierarchyIds(response: SearchResult): List<String> = response.hits.mapNotNull { hierarchyId(it.jsonObject) }

    fun convertCatalogHierarchyResponse(
        response: SearchResult,
        childrenCount: SearchResult? = null,
    ): List<ResponseHierarchy> {
        val parentsWithChildren =
            childrenCount
                ?.getAggregationBuckets("children")
                ?.mapNotNull { bucket -> bucket.jsonObject["key"]?.jsonPrimitive?.content }
                ?.toSet()
                ?: emptySet()

        return response.hits.map {
            val hit = it.jsonObject
            val source = hit["_source"] as? JsonObject ?: JsonObject(emptyMap())
            val document = IndexDocument(source)
            val uuid = hierarchyId(hit) ?: "?"
            ResponseHierarchy(
                uuid,
                document.title ?: uuid,
                // TODO: docType changed from the obj_class code to ingrid.document_type
                //  (e.g. InGridGeoDataset); confirm the portal clients accept these values.
                document.string("ingrid.document_type") ?: "?",
                uuid in parentsWithChildren,
                false,
            )
        }
    }

    private fun hierarchyId(hit: JsonObject): String? =
        (hit["_source"] as? JsonObject)?.let { IndexDocument(it).id }
            ?: hit["_id"]?.jsonPrimitive?.content
}
