package de.ingrid.ingridapi.core.services

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

fun JsonObject.flattenKeys(): JsonObject {
    data class Values(
        val elements: MutableList<JsonElement> = mutableListOf(),
        var isArray: Boolean = false,
    )

    val valuesByPath = linkedMapOf<String, Values>()

    fun add(
        path: String,
        value: JsonElement?,
        isArray: Boolean,
    ) {
        if (path.isEmpty()) return
        val values = valuesByPath.getOrPut(path) { Values() }
        value?.let(values.elements::add)
        values.isArray = values.isArray || isArray
    }

    fun walk(
        element: JsonElement,
        path: String,
        isArray: Boolean = false,
    ) {
        when (element) {
            is JsonObject -> {
                element.forEach { (key, value) ->
                    walk(value, if (path.isEmpty()) key else "$path.$key", isArray)
                }
            }

            is JsonArray -> {
                if (element.isEmpty()) {
                    add(path, null, true)
                } else if (element.any { it is JsonObject }) {
                    element.forEach { value -> walk(value, path, true) }
                } else {
                    element.forEach { value -> add(path, value, true) }
                }
            }

            else -> {
                add(path, element, isArray)
            }
        }
    }

    walk(this, "")
    return JsonObject(
        valuesByPath.mapValues { (_, values) ->
            if (values.isArray || values.elements.size != 1) {
                JsonArray(values.elements)
            } else {
                values.elements.single()
            }
        },
    )
}

fun JsonObject.getPath(path: String): JsonElement? {
    if (path.isEmpty()) return null

    val matches = mutableListOf<JsonElement>()

    fun visit(
        element: JsonElement,
        remainingPath: String,
    ) {
        if (remainingPath.isEmpty()) {
            matches.add(element)
            return
        }

        when (element) {
            is JsonObject -> {
                element[remainingPath]?.let(matches::add)
                element.forEach { (key, value) ->
                    if (remainingPath.startsWith("$key.")) {
                        visit(value, remainingPath.substring(key.length + 1))
                    }
                }
            }

            is JsonArray -> {
                element.forEach { value -> visit(value, remainingPath) }
            }

            else -> {
                Unit
            }
        }
    }

    visit(this, path)
    if (matches.isEmpty()) return null
    if (matches.size == 1) return matches.single()

    return JsonArray(
        matches.flatMap { value ->
            if (value is JsonArray) value else listOf(value)
        },
    )
}

fun JsonElement?.asSafeString(): String =
    when (this) {
        null -> ""
        is JsonPrimitive -> contentOrNull ?: ""
        else -> toString()
    }
