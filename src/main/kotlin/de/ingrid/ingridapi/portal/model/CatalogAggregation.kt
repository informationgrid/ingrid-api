package de.ingrid.ingridapi.portal.model

import de.ingrid.ingridapi.core.services.flattenKeys
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Source(
    @JsonNames("collection.name", "dataSourceName")
    val collectionName: String? = null,
    private val partner: JsonElement? = null,
    private val datatype: JsonElement? = null,
) {
    fun getPartner(): List<String> =
        if (partner is JsonPrimitive) {
            listOf(partner.content)
        } else {
            partner?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        }

    fun getDatatype(): List<String> =
        if (datatype is JsonPrimitive) {
            listOf(datatype.content)
        } else {
            datatype?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        }
}

private object FlattenedSourceSerializer : JsonTransformingSerializer<Source>(Source.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        (element as? JsonObject)?.flattenKeys() ?: element
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Hit(
    @JsonNames("_source")
    @Serializable(with = FlattenedSourceSerializer::class)
    val source: Source,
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

@ExperimentalSerializationApi
@Serializable
data class HitSource(
    private val title: String,
    @JsonNames("isfolder") val isFolder: Boolean? = false,
    @JsonNames("t01_object.obj_class") val docType: String? = null,
    @JsonNames("t02_address.typ") private val addressType: JsonElement? = null,
    private val datatype: JsonElement? = null,
    @JsonNames("t02_address.title") private val personTitle: JsonElement? = null,
    @JsonNames("t02_address.firstname") private val firstName: JsonElement? = null,
    @JsonNames("t02_address.lastname") private val lastName: JsonElement? = null,
    @JsonNames("organisation") private val organisation: JsonElement? = null,
) {
    fun getDatatype(): List<String> = getContentAsList(datatype)

    fun getAddressTypeDatatype(): String = getFirstContent(addressType)

    fun getTitle(): String {
        if (docType.isNullOrEmpty()) {
            val personTitleString = getFirstContent(personTitle)
            val firstNameString = getFirstContent(firstName)
            val lastNameString = getFirstContent(lastName)
            val organisationString = getFirstContent(organisation)

            if (organisationString.trim().isNotEmpty()) {
                return organisationString.trim()
            }

            val personString =
                buildString {
                    if (personTitleString.trim().isNotEmpty()) {
                        append(personTitleString)
                    }

                    if (firstNameString.trim().isNotEmpty()) {
                        append(" $firstNameString")
                    }

                    if (lastNameString.trim().isNotEmpty()) {
                        append(" $lastNameString")
                    }
                }
            if (personString.trim().isNotEmpty()) {
                return personString.trim()
            }
        }
        return title
    }

    private fun getFirstContent(element: JsonElement?): String =
        if (element is JsonPrimitive) {
            element.content
        } else {
            element?.jsonArray?.map { it.jsonPrimitive.content }?.firstOrNull() ?: ""
        }

    private fun getContentAsList(element: JsonElement?): List<String> =
        if (element is JsonPrimitive) {
            listOf(element.content)
        } else {
            element?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        }
}
