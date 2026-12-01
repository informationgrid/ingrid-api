package de.ingrid.ingridapi.atom

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Test fixtures for the ATOM Download Service: sample index documents and ES hits. */
object AtomTestHelpers {
    /** A sample index document of a download service with one coupled dataset. */
    val SERVICE_SOURCE: JsonObject =
        Json
            .parseToJsonElement(
                """
                {
                  "id": "service-uuid-1",
                  "title": "Test Download Service",
                  "description": "Test service abstract",
                  "metadata": { "modified": "2024-01-31T12:00:00" },
                  "ingrid": {
                    "document_type": "InGridGeoService",
                    "licenses": [
                      { "type": "accessConstraints", "items": [ { "name": "otherRestrictions: Test restriction" } ] },
                      { "type": "useLimitations", "items": [ { "name": "Test use limitation" } ] }
                    ],
                    "cross_references": [
                      { "uuid": "dataset-uuid-1", "reference_type": "3600", "direction": "OUT" }
                    ]
                  },
                  "contacts": [
                    {
                      "role": "pointOfContact",
                      "name": "Test Organisation",
                      "communications": [ { "type": "email", "value": "test@example.org" } ]
                    }
                  ]
                }
                """.trimIndent(),
            ).jsonObject

    /** A sample index document of a coupled dataset with a download link. */
    val DATASET_SOURCE: JsonObject = datasetSource()

    /** Builds a dataset index document with the given download references. */
    fun datasetSource(
        references: String =
            """[ { "type": "download", "type_ref_uri": "https://registry.example.org/codelist/2000/9990", "title": "Dataset download", "url": "https://example.org/data/dataset-1.zip" } ]""",
    ): JsonObject =
        Json
            .parseToJsonElement(
                """
                {
                  "id": "dataset-uuid-1",
                  "title": "Test Dataset",
                  "description": "Test dataset abstract",
                  "metadata": { "modified": "2024-02-01" },
                  "ingrid": {
                    "document_type": "InGridGeoDataset",
                    "datasource_identifier": "https://example.org/datasets/dataset-1",
                    "licenses": [
                      { "type": "useLimitations", "items": [ { "name": "Dataset use limitation" } ] }
                    ]
                  },
                  "contacts": [
                    {
                      "role": "pointOfContact",
                      "name": "Dataset Organisation",
                      "communications": [ { "type": "email", "value": "dataset@example.org" } ]
                    }
                  ],
                  "spatials": [ { "bbox": [5.5, 49.5, 6.5, 50.5] } ],
                  "crs": [ "EPSG:25832" ],
                  "references": $references
                }
                """.trimIndent(),
            ).jsonObject

    /** Builds an Elasticsearch hit containing the given index document. */
    fun esHit(
        id: String,
        source: JsonObject,
    ): JsonObject =
        buildJsonObject {
            put("_index", "test-index")
            put("_id", id)
            put("_source", source)
        }
}
