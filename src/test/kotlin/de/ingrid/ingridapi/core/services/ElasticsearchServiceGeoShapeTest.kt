package de.ingrid.ingridapi.core.services

import de.ingrid.ingridapi.config.AppConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ElasticsearchServiceGeoShapeTest {
    @Test
    fun geoShapeEnvelopeProducesValidQuery() {
        val service = ElasticsearchService(AppConfig())
        val query = service.geoShapeEnvelope("spatial.geometries", listOf(-180.0, -90.0, 180.0, 90.0))

        val json = Json.parseToJsonElement(query.toString()).jsonObject
        val nested = json["nested"]!!.jsonObject
        assertEquals("spatial", nested["path"]!!.jsonPrimitive.content)
        assertEquals("true", nested["ignore_unmapped"]!!.jsonPrimitive.content)
        val geoShape = nested["query"]!!.jsonObject["geo_shape"]!!.jsonObject

        assertNull(geoShape["type"])
        assertNull(geoShape["relation"])

        val field = geoShape["spatial.geometries"]!!.jsonObject
        assertEquals("intersects", field["relation"]!!.jsonPrimitive.content)

        val shape = field["shape"]!!.jsonObject
        assertEquals("envelope", shape["type"]!!.jsonPrimitive.content)

        val coordinates = shape["coordinates"]!!.jsonArray.map { it.jsonArray.map { c -> c as JsonPrimitive } }
        coordinates.flatten().forEach { assertFalse(it.isString) }
        assertEquals(listOf(-180.0, 90.0), coordinates[0].map { it.double })
        assertEquals(listOf(180.0, -90.0), coordinates[1].map { it.double })
    }

    @Test
    fun normalizeBboxHandlesReversedCornersAnd3d() {
        val service = ElasticsearchService(AppConfig())

        assertEquals(listOf(-180.0, -90.0, 180.0, 90.0), service.normalizeBbox(listOf(180.0, 90.0, -180.0, -90.0)))
        assertEquals(listOf(10.0, 40.0, 20.0, 50.0), service.normalizeBbox(listOf(10.0, 50.0, 20.0, 40.0)))
        // antimeridian crossing stays untouched
        assertEquals(listOf(170.0, -10.0, -170.0, 10.0), service.normalizeBbox(listOf(170.0, -10.0, -170.0, 10.0)))
        // 3D bbox: minLon,minLat,minZ,maxLon,maxLat,maxZ
        assertEquals(listOf(8.0, 49.0, 9.0, 51.0), service.normalizeBbox(listOf(8.0, 49.0, 0.0, 9.0, 51.0, 100.0)))
    }
}
