package de.ingrid.ingridapi.core.services

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** A small, typed view over a document stored in the InGrid index. */
data class IndexDocument(
    val source: JsonObject,
) {
    val id: String? get() = string("id")
    val title: String? get() = string("title")
    val description: String? get() = string("description")

    fun element(path: String): JsonElement? =
        path.split('.').fold(source as JsonElement?) { current, part ->
            (current as? JsonObject)?.get(part)
        }

    fun string(path: String): String? = (element(path) as? JsonPrimitive)?.contentOrNull

    fun strings(path: String): List<String> =
        when (val value = element(path)) {
            is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> value.contentOrNull?.let(::listOf) ?: emptyList()
            else -> emptyList()
        }

    fun objects(path: String): List<JsonObject> =
        (element(path) as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

    fun downloadReferences(): List<JsonObject> =
        objects("references").filter { reference ->
            val type = reference["type"].asSafeString().lowercase()
            val typeUri = reference["type_ref_uri"].asSafeString().lowercase()
            typeUri.endsWith("/2000/9990") ||
                typeUri.endsWith("/9990") ||
                type.contains("9990") ||
                type.contains("download of data") ||
                type == "download" ||
                type == "datendownload"
        }

    fun geometries(): List<JsonElement> = objects("spatials").mapNotNull { it["geometry"] }

    fun geometry(): JsonElement? {
        val geometries = geometries()
        return when (geometries.size) {
            0 -> {
                null
            }

            1 -> {
                geometries.single()
            }

            else -> {
                buildJsonObject {
                    put("type", "GeometryCollection")
                    put("geometries", JsonArray(geometries))
                }
            }
        }
    }

    fun enclosingBbox(): List<Double>? {
        val boxes =
            objects("spatials").mapNotNull { spatial ->
                (spatial["bbox"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() }
                    ?.takeIf { it.size == 4 }
            }
        if (boxes.isEmpty()) return null
        return listOf(
            boxes.minOf { it[0] },
            boxes.minOf { it[1] },
            boxes.maxOf { it[2] },
            boxes.maxOf { it[3] },
        )
    }

    fun contact(role: String): JsonObject? =
        objects("contacts").firstOrNull {
            it["role"].asSafeString().equals(role, ignoreCase = true)
        } ?: objects("contacts").firstOrNull()

    fun contactValue(
        contact: JsonObject?,
        type: String,
    ): String? =
        contact
            ?.get("communications")
            .let { it as? JsonArray }
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { it["type"].asSafeString().equals(type, ignoreCase = true) }
            ?.get("value")
            .asSafeString()
            .takeIf(String::isNotBlank)
}
