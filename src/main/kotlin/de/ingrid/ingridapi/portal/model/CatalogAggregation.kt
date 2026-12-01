package de.ingrid.ingridapi.portal.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class Datasource(
    val name: String? = null,
)

@Serializable
data class SourceMetadata(
    val datasource: Datasource? = null,
    private val partner: JsonElement? = null,
    @SerialName("data_type") private val dataType: JsonElement? = null,
) {
    fun getPartner(): List<String> = getContentAsList(partner)

    fun getDataType(): List<String> = getContentAsList(dataType)
}

@Serializable
data class Source(
    val metadata: SourceMetadata? = null,
) {
    val collectionName: String?
        get() = metadata?.datasource?.name

    fun getPartner(): List<String> = metadata?.getPartner() ?: emptyList()

    fun getDatatype(): List<String> = metadata?.getDataType() ?: emptyList()
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Hit(
    @JsonNames("_source") val source: Source,
)

@Serializable
data class HitsWrapper(
    val hits: List<Hit>,
)

@Serializable
data class Info(
    val hits: HitsWrapper,
)

@Serializable
data class JsonResponse(
    val key: String,
    val info: Info,
) {
    fun getSource(): Source? =
        info.hits.hits
            .firstOrNull()
            ?.source
}

private fun getContentAsList(element: JsonElement?): List<String> =
    when (element) {
        null -> emptyList()
        is JsonPrimitive -> listOf(element.content)
        else -> element.jsonArray.map { it.jsonPrimitive.content }
    }
