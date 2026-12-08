package de.ingrid.ingridapi.dcatap

import com.jillesvangurp.ktsearch.total
import de.ingrid.ingridapi.atom.requestBaseUrl
import de.ingrid.ingridapi.dcatap.services.DcatApService
import de.ingrid.ingridapi.ogc.records.items.GeoDcatConfig
import de.ingrid.ingridapi.ogc.records.items.GeoDcatMapper
import io.github.smiley4.ktoropenapi.get
import io.github.smiley4.ktoropenapi.openApi
import io.github.smiley4.ktoropenapi.route
import io.github.smiley4.ktorswaggerui.swaggerUI
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
import io.ktor.server.application.Application
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.routing
import java.io.StringWriter

fun Application.configureDcatApRouting() {
    val root =
        environment.config
            .propertyOrNull("ktor.deployment.rootPath")
            ?.getString()
            ?.trimEnd('/') ?: ""

    routing {
        route("dcat-ap", { specName = "dcat-ap" }) {
            route("api.json") {
                openApi("dcat-ap")
            }
            swaggerUI("$root/dcat-ap/api.json")

            get("search", {
                description = "Returns generated DCAT-AP.de RDF/XML documents from active indices."
                request {
                    queryParameter<String>("query") {
                        description =
                            "Optional Elasticsearch query-string filter, combined with the configured base query."
                    }
                    queryParameter<Int>("limit") {
                        description = "Maximum number of documents to return; defaults to 10."
                    }
                    queryParameter<Int>("offset") {
                        description = "Number of documents to skip; defaults to 0."
                    }
                }
                response {
                    HttpStatusCode.OK to { description = "Generated DCAT-AP.de RDF/XML" }
                    HttpStatusCode.BadRequest to { description = "Unknown or invalid query parameter" }
                }
            }) {
                val queryParameters = call.request.queryParameters
                if (queryParameters.names().any { it !in setOf("query", "limit", "offset") }) {
                    return@get call.respond(HttpStatusCode.BadRequest)
                }

                val limitParameter = queryParameters["limit"]
                val limit =
                    limitParameter?.toIntOrNull() ?: if (limitParameter == null) {
                        10
                    } else {
                        return@get call.respond(HttpStatusCode.BadRequest)
                    }
                val offsetParameter = queryParameters["offset"]
                val offset =
                    offsetParameter?.toIntOrNull() ?: if (offsetParameter == null) {
                        0
                    } else {
                        return@get call.respond(HttpStatusCode.BadRequest)
                    }
                val query = queryParameters["query"]
                val baseQuery = environment.config.propertyOrNull("ktor.dcat.basequery")?.getString()
                val service = dependencies.resolve<DcatApService>()
                val searchResponse = service.getRecords(limit, offset, baseQuery, query)
                val catalogIdsByIndex = service.getCatalogIdsByIndex()
                val baseUrl = requestBaseUrl(call, root)
                val config = GeoDcatConfig.from(environment.config)
                val model = GeoDcatMapper.emptyModel()

                val hits = searchResponse?.hits?.hits.orEmpty()
                hits.forEach { hit ->
                    val record = hit.source ?: return@forEach
                    val itemModel =
                        GeoDcatMapper.map(
                            record,
                            catalogIdsByIndex[hit.index] ?: hit.index,
                            hit.id,
                            baseUrl,
                            config,
                        )
                    model.add(itemModel)
                    model.setNsPrefixes(itemModel.nsPrefixMap)
                }
                val pagingUrl =
                    URLBuilder()
                        .takeFrom("$baseUrl/dcat-ap/search")
                        .apply {
                            query?.takeIf { it.isNotBlank() }?.let { parameters.append("query", it) }
                        }.build()
                        .toString()
                GeoDcatMapper.addPagedCollection(
                    model,
                    pagingUrl,
                    searchResponse?.total ?: 0L,
                    limit,
                    offset,
                    bbox = null,
                    format = null,
                )

                val writer = StringWriter()
                model.write(writer, "RDF/XML-ABBREV")
                call.respondText(writer.toString(), ContentType.parse("application/rdf+xml"))
            }
        }
    }
}
