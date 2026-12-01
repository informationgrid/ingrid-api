package de.ingrid.ingridapi.ogc.records.items

import com.jillesvangurp.ktsearch.SearchResponse
import de.ingrid.ingridapi.core.services.asSafeString
import de.ingrid.ingridapi.ogc.records.FeatureCollection
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import kotlinx.serialization.json.JsonObject

class IsoItemsExporter : ItemsExporter {
    override suspend fun respond(
        call: ApplicationCall,
        featureCollection: FeatureCollection,
        searchResponse: SearchResponse?,
        limit: Int,
        offset: Int,
        bbox: String?,
    ) {
        // Return each stored ISO document in an aggregated XML document.
        val transformed =
            searchResponse
                ?.hits
                ?.hits
                ?.mapNotNull { hit ->
                    val iso =
                        hit.source
                            ?.get("exports")
                            ?.let { (it as? JsonObject)?.get("iso") }
                            .asSafeString()
                    if (iso.isBlank()) null else stripXmlDeclaration(iso)
                } ?: emptyList()

        val xml =
            buildString {
                append("<isoCollection>")
                transformed.forEach { append(it) }
                append("</isoCollection>")
            }
        call.respondText(xml, ContentType.Application.Xml)
    }

    override suspend fun respondSingle(
        call: ApplicationCall,
        record: JsonObject?,
        catalogId: String,
        recordId: String,
    ) {
        if (record == null) {
            call.respond(HttpStatusCode.NotFound)
            return
        }

        val iso = record["exports"]?.let { (it as? JsonObject)?.get("iso") }.asSafeString()
        if (iso.isBlank()) {
            call.respond(HttpStatusCode.NotFound)
            return
        }

        call.respondText(iso, ContentType.Application.Xml)
    }

    internal fun stripXmlDeclaration(xml: String): String = xml.replaceFirst(Regex("^\\s*<\\?xml[^?]*\\?>\\s*"), "")
}
