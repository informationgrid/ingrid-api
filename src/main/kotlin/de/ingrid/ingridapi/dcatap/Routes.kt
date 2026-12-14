package de.ingrid.ingridapi.dcatap

import com.jillesvangurp.ktsearch.total
import de.ingrid.ingridapi.atom.requestBaseUrl
import de.ingrid.ingridapi.dcatap.services.DcatApService
import de.ingrid.ingridapi.ogc.records.items.GeoDcatConfig
import de.ingrid.ingridapi.ogc.records.items.GeoDcatMapper
import de.ingrid.ingridapi.plugins.openApiDoc
import de.ingrid.ingridapi.plugins.openApiSpecSource
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
import io.ktor.openapi.OpenApiInfo
import io.ktor.openapi.jsonSchema
import io.ktor.server.application.Application
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.plugins.swagger.swaggerUI
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.server.routing.openapi.hide
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.utils.io.ExperimentalKtorApi
import java.io.StringWriter

/** Metadata of the OpenAPI specification of the DCAT-AP.de API. */
private val DCAT_AP_INFO =
    OpenApiInfo(
        title = "DCAT-AP.de API",
        description = "Generated DCAT-AP.de RDF/XML documents from all active indices.",
        version = "latest",
    )

@OptIn(ExperimentalKtorApi::class)
fun Application.configureDcatApRouting() {
    val root =
        environment.config
            .propertyOrNull("ktor.deployment.rootPath")
            ?.getString()
            ?.trimEnd('/') ?: ""

    routing {
        route("dcat-ap") {
            route("api.json") {
                get {
                    val doc = call.application.openApiDoc("/dcat-ap", DCAT_AP_INFO)
                    call.respondText(doc.content, doc.contentType)
                }.hide()
            }
            swaggerUI("swagger") {
                info = DCAT_AP_INFO
                source = openApiSpecSource("/dcat-ap")
                remotePath = "openapi.json"
            }

            get("search") {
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
            }.describe {
                description = "Returns generated DCAT-AP.de RDF/XML documents from active indices."
                parameters {
                    query("query") {
                        description =
                            "Optional Elasticsearch query-string filter, combined with the configured base query."
                        schema = jsonSchema<String>()
                    }
                    query("limit") {
                        description = "Maximum number of documents to return; defaults to 10."
                        schema = jsonSchema<Int>()
                    }
                    query("offset") {
                        description = "Number of documents to skip; defaults to 0."
                        schema = jsonSchema<Int>()
                    }
                }
                responses {
                    HttpStatusCode.OK { description = "Generated DCAT-AP.de RDF/XML" }
                    HttpStatusCode.BadRequest { description = "Unknown or invalid query parameter" }
                }
            }
        }
    }
}
