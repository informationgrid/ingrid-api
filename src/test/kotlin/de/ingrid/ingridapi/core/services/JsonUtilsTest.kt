package de.ingrid.ingridapi.core.services

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JsonUtilsTest {
    @Test
    fun `flattens nested objects and preserves existing dotted keys`() {
        val source = Json.parseToJsonElement("""{"t01_object":{"obj_class":"0"},"flat.key":"value"}""").jsonObject

        assertEquals(
            Json.parseToJsonElement("""{"t01_object.obj_class":"0","flat.key":"value"}""").jsonObject,
            source.flattenKeys(),
        )
    }

    @Test
    fun `flattens arrays of objects and preserves primitive array shape`() {
        val source =
            Json
                .parseToJsonElement(
                    """{"children":[{"object_node":{"obj_uuid":"a"}},{"object_node":{"obj_uuid":"b"}}],"single":[1],"singleObject":[{"x":1}]}""",
                ).jsonObject

        assertEquals(
            Json
                .parseToJsonElement(
                    """{"children.object_node.obj_uuid":["a","b"],"single":[1],"singleObject.x":[1]}""",
                ).jsonObject,
            source.flattenKeys(),
        )
    }

    @Test
    fun `merges flat and nested values when flattening`() {
        val source = Json.parseToJsonElement("""{"a.b":"flat","a":{"b":"nested"}}""").jsonObject

        assertEquals(Json.parseToJsonElement("""{"a.b":["flat","nested"]}""").jsonObject, source.flattenKeys())
    }

    @Test
    fun `gets flat nested and array-backed paths`() {
        val source =
            Json
                .parseToJsonElement(
                    """{"flat.path":"flat","flat":{"path":"nested"},"dotted.segment":{"path":"partial"},"children":[{"node":{"uuid":"a"}},{"node":{"uuid":"b"}}]}""",
                ).jsonObject

        assertEquals(Json.parseToJsonElement("""["flat","nested"]"""), source.getPath("flat.path"))
        assertEquals(Json.parseToJsonElement("\"partial\""), source.getPath("dotted.segment.path"))
        assertEquals(Json.parseToJsonElement("""["a","b"]"""), source.getPath("children.node.uuid"))
        assertNull(source.getPath("missing.path"))
    }
}
