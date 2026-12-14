package de.ingrid.ingridapi.opensearch

import de.ingrid.ingridapi.opensearch.service.DescriptorRenderer
import de.ingrid.ingridapi.opensearch.service.LegacySupport
import de.ingrid.ingridapi.opensearch.service.OpenSearchParams
import de.ingrid.ingridapi.opensearch.service.OpenSearchService
import de.ingrid.ingridapi.opensearch.service.RssRenderer
import de.ingrid.ingridapi.opensearch.service.UvpSupport
import de.ingrid.ingridapi.plugins.openApiDoc
import de.ingrid.ingridapi.plugins.openApiSpecSource
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.openapi.OpenApiInfo
import io.ktor.openapi.jsonSchema
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.html.respondHtml
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.swagger.swaggerUI
import io.ktor.server.request.path
import io.ktor.server.request.queryString
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.server.routing.openapi.hide
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.utils.io.ExperimentalKtorApi
import kotlinx.html.a
import kotlinx.html.article
import kotlinx.html.body
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.head
import kotlinx.html.header
import kotlinx.html.li
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.p
import kotlinx.html.title
import kotlinx.html.ul
import kotlinx.html.unsafe

/** Configuration of the OpenSearch interface, read from the `ktor.opensearch` section. */
internal class OpenSearchConfig(
    config: io.ktor.server.config.ApplicationConfig,
) {
    val shortName: String = config.propertyOrNull("ktor.opensearch.shortName")?.getString() ?: "InGrid OpenSearch"
    val description: String =
        config.propertyOrNull("ktor.opensearch.description")?.getString()
            ?: "Here you can search inside the InGrid data space."
    val tags: String = config.propertyOrNull("ktor.opensearch.tags")?.getString() ?: "ingrid opensearch web"
    val contact: String = config.propertyOrNull("ktor.opensearch.contact")?.getString() ?: ""
    val channelDescription: String =
        config.propertyOrNull("ktor.opensearch.channelDescription")?.getString() ?: "Search results"
    val detailsUrl: String = config.propertyOrNull("ktor.opensearch.detailsUrl")?.getString() ?: ""
    val maxHitsPerPage: Int =
        config.propertyOrNull("ktor.opensearch.maxHitsPerPage")?.getString()?.toIntOrNull() ?: 100
}

/** Metadata of the OpenAPI specification of the OpenSearch API. */
private val OPENSEARCH_INFO =
    OpenApiInfo(
        title = "OpenSearch API",
        description =
            "OpenSearch 1.1 interface to search the InGrid data space. " +
                "Results are returned as RSS 2.0 with OpenSearch response elements.",
        version = "latest",
    )

@OptIn(ExperimentalKtorApi::class)
fun Application.configureOpenSearchRouting() {
    val root =
        environment.config
            .propertyOrNull("ktor.deployment.rootPath")
            ?.getString()
            ?.trimEnd('/') ?: ""
    val config = OpenSearchConfig(environment.config)
    // --- UVP: parse the UVP-specific channel settings ---
    val uvpChannelConfig = UvpSupport.parseChannelConfig(environment.config)
    // --- LEGACY: load metadata access settings for the optional InGrid response elements ---
    val legacyConfig = LegacySupport.parseConfig(environment.config)

    routing {
        route("opensearch") {
            // Landing page at '/opensearch' and '/opensearch/'
            get {
                handleLandingPage(call, root)
            }.describe {
                description = "The landing page of this OpenSearch API."
            }.describeDefaultParams()

            // Trailing-slash variant of the landing page, excluded from the specification
            get("/") {
                handleLandingPage(call, root)
            }.hide()

            // Serve the OpenAPI JSON for OpenSearch at '/opensearch/api'
            route("api") {
                get {
                    val doc = call.application.openApiDoc("/opensearch", OPENSEARCH_INFO)
                    call.respondText(doc.content, doc.contentType)
                }.hide()
            }

            // Swagger UI for OpenSearch at '/opensearch/swagger'
            swaggerUI("swagger") {
                info = OPENSEARCH_INFO
                source = openApiSpecSource("/opensearch")
                remotePath = "openapi.json"
            }

            // The OpenSearch query endpoint at '/opensearch/query'
            get("query") {
                val format = call.request.queryParameters["format"] ?: "rss"
                if (format != "rss") {
                    call.respondText(
                        "Unsupported format '$format'. Only 'rss' is supported.",
                        ContentType.Text.Plain,
                        HttpStatusCode.BadRequest,
                    )
                    return@get
                }

                val params =
                    OpenSearchParams(
                        query = call.request.queryParameters["q"] ?: "",
                        page =
                            call.request.queryParameters["p"]
                                ?.toIntOrNull()
                                ?.takeIf { it > 0 } ?: 1,
                        hitsPerPage =
                            (
                                call.request.queryParameters["h"]
                                    ?.toIntOrNull()
                                    ?.takeIf { it > 0 } ?: 10
                            ).coerceAtMost(config.maxHitsPerPage),
                        channelTitle = call.request.queryParameters["title"],
                        // --- UVP: activate the UVP-specific response with `uvp=1` (legacy semantics) ---
                        withUvp = (call.request.queryParameters[UvpSupport.REQUEST_PARAM]?.toIntOrNull() ?: 0) == 1,
                        // --- LEGACY: parse the old query parameter set in one place ---
                        legacy = LegacySupport.parse(call.request.queryParameters),
                    )

                val service = dependencies.resolve<OpenSearchService>()
                val result = service.search(params)
                val baseUrl = requestBaseUrl(call, root)
                val rss =
                    RssRenderer.render(
                        params = params,
                        result = result,
                        baseUrl = baseUrl,
                        selfUrl = baseUrl + call.request.path() + "?" + call.request.queryString(),
                        channelDescription = config.channelDescription,
                        detailsUrlTemplate = config.detailsUrl,
                        uvpChannelConfig = uvpChannelConfig,
                        legacyConfig = legacyConfig,
                    )
                call.respondText(rss, ContentType.parse("application/rss+xml"))
            }.describe {
                description =
                    "OpenSearch 1.1 query endpoint. Executes an InGrid query string against the Elasticsearch " +
                    "indices of all active catalogs and returns the results as RSS 2.0 with OpenSearch " +
                    "response elements and InGrid extensions. Legacy query parameters provide optional " +
                    "GeoRSS fields, InGrid metadata, metadata details, item links, and search timeouts."
                parameters {
                    query("q") {
                        description =
                            "The InGrid query string, e.g. 'wasser', '\"wind energy\" -solar' or " +
                            "'title:boden datatype:default ranking:score'. Empty query matches all documents."
                        schema = jsonSchema<String>()
                    }
                    query("p") {
                        description = "The result page, starting at 1. Defaults to 1."
                        schema = jsonSchema<Int>()
                    }
                    query("h") {
                        description = "The number of hits per result page. Defaults to 10, maximum " +
                            "${config.maxHitsPerPage}."
                        schema = jsonSchema<Int>()
                    }
                    query("title") {
                        description = "Optional channel title of the RSS response."
                        schema = jsonSchema<String>()
                    }
                    query("format") {
                        description = "Output format: 'rss' (default). 'rdf' (DCAT-AP.DE) is not supported yet."
                        schema = jsonSchema<String>()
                    }
                    // --- UVP: legacy parameter of the UVP-Verbund, isolated in UvpSupport and
                    // removed together with it when it is not needed anymore ---
                    query("uvp") {
                        description =
                            "Set to 1 to deliver the UVP-specific response format of the UVP-Verbund: " +
                            "no OpenSearch response elements, channel pubDate of the most recent hit and " +
                            "UVP item elements (guid, author, pubDate, uvp:latest-phase)."
                        schema = jsonSchema<Int>()
                    }
                }
                responses {
                    HttpStatusCode.OK {
                        description = "The search result as RSS 2.0 document with OpenSearch elements"
                    }
                    HttpStatusCode.BadRequest {
                        description = "Invalid parameter"
                    }
                }
            }.describeLegacyParams()

            // The OpenSearch Description Document at '/opensearch/descriptor'
            get("descriptor") {
                val renderer =
                    DescriptorRenderer(
                        shortName = config.shortName,
                        description = config.description,
                        tags = config.tags,
                        contact = config.contact,
                    )
                call.respondText(
                    renderer.render(requestBaseUrl(call, root)),
                    ContentType.parse("application/opensearchdescription+xml"),
                )
            }.describe {
                description = "The OpenSearch Description Document (OSDD) of this search interface."
                responses {
                    HttpStatusCode.OK {
                        description = "The OpenSearch Description Document"
                    }
                }
            }
        }
    }
}

/** Adds the request documentation for parameters retained from ingrid-interface-search. */
@OptIn(ExperimentalKtorApi::class)
private fun Route.describeLegacyParams(): Route =
    describe {
        parameters {
            query("georss") {
                description = "Set to 1 to include GeoRSS bounding boxes and feature names."
                schema = jsonSchema<Int>()
            }
            query("ingrid") {
                description = "Set to 1 to include legacy InGrid metadata fields."
                schema = jsonSchema<Int>()
            }
            query("detail") {
                description = "Set to 1 with ingrid=1 to embed the IDF metadata XML."
                schema = jsonSchema<Int>()
            }
            query("xml") {
                description = "Set to 1 to link result items back to this OpenSearch endpoint."
                schema = jsonSchema<Int>()
            }
            query("t") {
                description = "Legacy search timeout in milliseconds; values above 60000 are capped."
                schema = jsonSchema<Int>()
            }
            query("docid") {
                description = "Legacy document identifier parameter."
                schema = jsonSchema<String>()
            }
            query("docuuid") {
                description = "Legacy document UUID parameter."
                schema = jsonSchema<String>()
            }
            query("altdocid") {
                description = "Legacy alternate document identifier parameter."
                schema = jsonSchema<String>()
            }
            query("plugid") {
                description = "Legacy InGrid plug identifier parameter."
                schema = jsonSchema<String>()
            }
        }
    }

private suspend fun handleLandingPage(
    call: ApplicationCall,
    root: String,
) {
    call.respondHtml {
        attributes["data-theme"] = "light"
        head {
            meta(charset = "utf-8")
            meta("viewport", "width=device-width, initial-scale=1")
            title("OpenSearch API")
            unsafe {
                +
                    """
                    <link rel="stylesheet" href="https://cdn.jsdelivr.net/npm/@picocss/pico@2/css/pico.min.css">
                    <style>
                        body { background-color: #f4f7f9; }
                        main { padding-top: 3rem; padding-bottom: 3rem; }
                        .api-card { padding: 1.5rem; border-left: 6px solid #1565c0; margin-bottom: 2rem; }
                    </style>
                    """.trimIndent()
            }
        }
        body {
            main(classes = "container") {
                header {
                    h1 { +"OpenSearch API" }
                    p {
                        +"OpenSearch 1.1 interface to search the InGrid data space. Results are returned as RSS 2.0 with OpenSearch response elements and InGrid extensions."
                    }
                }
                article(classes = "api-card") {
                    h2 { +"Endpoints" }
                    ul {
                        li {
                            a(href = "$root/opensearch/swagger") { +"Swagger UI" }
                            p { +"Interactive documentation of this API." }
                        }
                        li {
                            a(href = "$root/opensearch/descriptor") { +"OpenSearch Description Document" }
                            p { +"The OSDD to register this search engine in browsers and applications." }
                        }
                        li {
                            a(href = "$root/opensearch/query?q=boden&h=10&p=1") { +"Example query" }
                            p { +"Search for 'boden' as RSS 2.0 feed." }
                        }
                    }
                }
            }
        }
    }
}

/** Builds the absolute base URL (scheme, host, optional port, context path) of the request. */
internal fun requestBaseUrl(
    call: ApplicationCall,
    root: String = "",
): String {
    val origin = call.request.origin
    val isDefaultPort =
        (origin.scheme == "https" && origin.serverPort == 443) ||
            (origin.scheme == "http" && (origin.serverPort == 80 || origin.serverPort <= 0))
    val port = if (isDefaultPort) "" else ":${origin.serverPort}"
    return "${origin.scheme}://${origin.serverHost}$port$root"
}

/** Documents the success/error responses. */
@OptIn(ExperimentalKtorApi::class)
private fun Route.describeDefaultParams(): Route =
    describe {
        responses {
            HttpStatusCode.OK {
                description = "Successful response"
            }
            HttpStatusCode.BadRequest {
                description = "Invalid parameter"
            }
        }
    }
