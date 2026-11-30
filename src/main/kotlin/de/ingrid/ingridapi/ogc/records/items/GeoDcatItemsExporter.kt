package de.ingrid.ingridapi.ogc.records.items

import com.jillesvangurp.ktsearch.SearchResponse
import com.jillesvangurp.ktsearch.total
import de.ingrid.ingridapi.atom.requestBaseUrl
import de.ingrid.ingridapi.ogc.records.FeatureCollection
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import kotlinx.serialization.json.JsonObject
import org.apache.jena.rdf.model.Model
import java.io.StringWriter

/**
 * Exporter for GeoDCAT (RDF/XML) format (application/rdf+xml)
 */
class GeoDcatItemsExporter : ItemsExporter {
    private fun createGeoDcatModel(
        record: JsonObject,
        catalogId: String,
        recordId: String,
        baseUrl: String,
        config: GeoDcatConfig,
    ): Model {
        return GeoDcatMapper.map(record, catalogId, recordId, baseUrl, config)
    }

    override suspend fun respond(
        call: ApplicationCall,
        featureCollection: FeatureCollection,
        searchResponse: SearchResponse?,
        limit: Int,
        offset: Int,
        bbox: String?,
    ) {
        val config = GeoDcatConfig.from(call.application.environment.config)
        val rootPath =
            call.application.environment.config
                .propertyOrNull("ktor.deployment.rootPath")
                ?.getString()
                ?.trimEnd('/') ?: ""
        val catalogId = featureCollection.name

        val mainModel = GeoDcatMapper.emptyModel()
        val baseUrl = requestBaseUrl(call, rootPath)

        searchResponse?.hits?.hits?.forEach { hit ->
            val record = hit.source ?: return@forEach
            val recordId = hit.id
            val itemUri = "$baseUrl/ogc/records/collections/$catalogId/items/$recordId"
            val storedModel = GeoDcatMapper.storedRdf(record)?.let { rdf ->
                GeoDcatMapper.parseStoredRdf(rdf, itemUri)
            }
            if (storedModel != null) {
                GeoDcatMapper.mergeStoredRdf(mainModel, storedModel, catalogId, baseUrl, record, config)
            } else {
                val itemModel = createGeoDcatModel(record, catalogId, recordId, baseUrl, config)
                mainModel.add(itemModel)
                mainModel.setNsPrefixes(itemModel.nsPrefixMap)
            }
        }
        GeoDcatMapper.addPagedCollection(
            mainModel,
            "$baseUrl/ogc/records/collections/$catalogId/items",
            searchResponse?.total ?: 0L,
            limit,
            offset,
            bbox,
        )

        val writer = StringWriter()
        mainModel.write(writer, "RDF/XML-ABBREV")
        call.respondText(writer.toString(), ContentType.parse("application/rdf+xml"))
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

        val rootPath =
            call.application.environment.config
                .propertyOrNull("ktor.deployment.rootPath")
                ?.getString()
                ?.trimEnd('/') ?: ""

        try {
            val baseUrl = requestBaseUrl(call, rootPath)
            val itemUri = "$baseUrl/ogc/records/collections/$catalogId/items/$recordId"
            val storedRdf = GeoDcatMapper.storedRdf(record)
            if (storedRdf != null && GeoDcatMapper.parseStoredRdf(storedRdf, itemUri) != null) {
                call.respondText(storedRdf, ContentType.parse("application/rdf+xml"))
                return
            }
            val config = GeoDcatConfig.from(call.application.environment.config)
            val model = createGeoDcatModel(record, catalogId, recordId, baseUrl, config)
            val writer = StringWriter()
            model.write(writer, "RDF/XML-ABBREV")
            call.respondText(writer.toString(), ContentType.parse("application/rdf+xml"))
        } catch (e: Exception) {
            call.respond(HttpStatusCode.InternalServerError, "Error generating GeoDCAT format: ${e.message}")
        }
    }
}
