package de.ingrid.ingridapi.atom

import de.ingrid.ingridapi.atom.render.AtomBuilders
import de.ingrid.ingridapi.atom.service.AtomUrlBuilder
import de.ingrid.ingridapi.atom.service.DatasetFeedRequest
import de.ingrid.ingridapi.atom.service.DatasetFeedProducer
import de.ingrid.ingridapi.atom.service.OpensearchDescriptionProducer
import de.ingrid.ingridapi.atom.service.ServiceFeedProducer
import de.ingrid.ingridapi.atom.service.ServiceFeedListRequest
import de.ingrid.ingridapi.atom.service.ServiceFeedRequest
import de.ingrid.ingridapi.plugins.openApiDoc
import de.ingrid.ingridapi.plugins.openApiSpecSource
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.openapi.OpenApiInfo
import io.ktor.openapi.jsonSchema
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.http.content.staticResources
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.swagger.swaggerUI
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.server.routing.openapi.hide
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.utils.io.ExperimentalKtorApi

private const val ATOM_CONTENT_TYPE = "application/atom+xml"
private const val OPENSEARCH_DESCRIPTION_CONTENT_TYPE = "application/opensearchdescription+xml"

/** Metadata of the OpenAPI specification of the ATOM Download Service. */
private val ATOM_INFO =
    OpenApiInfo(
        title = "ATOM Download Service",
        description =
            "INSPIRE ATOM Download Service interface to the InGrid data space. " +
                "Lists download services as Atom feeds and provides the download links of their datasets.",
        version = "latest",
    )

/**
 * The Atom Download Service: the Atom feed endpoints and the static website of the
 * ATOM-Feed-Client (served from the `static` directory of the `atom-feed-client` dependency).
 *
 * This is the migration of the servlet and the static resource handler of
 * `de.ingrid.iface.IFaceServer` (ingrid-interface-search): the static website of the client
 * is served at the root of the download service, and requests to paths without a static
 * resource fall through to the Atom feed endpoints, like the Jetty `ResourceHandler` of the
 * legacy implementation let requests pass for resources that do not exist.
 */
@OptIn(ExperimentalKtorApi::class)
fun Application.configureAtomRouting() {
    val root =
        environment.config
            .propertyOrNull("ktor.deployment.rootPath")
            ?.getString()
            ?.trimEnd('/') ?: ""

    routing {
        route("atom") {
            // The static website of the ATOM-Feed-Client at '/atom/...' (welcome file
            // 'index.html'), like the Jetty ResourceHandler of the legacy implementation.
            // The tailcard route has the lowest priority, so all Atom feed endpoints below
            // take precedence.
            staticResources("/", "static") {
                enableAutoHeadResponse()
            }

            // The website of the ATOM-Feed-Client at '/atom/' (welcome file 'index.html').
            // Note: in Ktor, a route with a trailing slash ('/') matches requests WITH the
            // trailing slash only, so this handler only serves '/atom/'.
            get("/") {
                serveWelcomeFile(call)
            }.hide()

            // Redirect '/atom' to '/atom/' so that the relative URLs of the client
            // ('./service-list', ...) resolve correctly, like the welcome file handling
            // of the Jetty ResourceHandler of the legacy implementation
            get {
                call.respondRedirect("$root/atom/")
            }.hide()

            // Serve the OpenAPI JSON for the ATOM Download Service at '/atom/api'
            route("api") {
                get {
                    val doc = call.application.openApiDoc("/atom", ATOM_INFO)
                    call.respondText(doc.content, doc.contentType)
                }.hide()
            }

            // Swagger UI for the ATOM Download Service at '/atom/swagger'
            swaggerUI("swagger") {
                info = ATOM_INFO
                source = openApiSpecSource("/atom")
                remotePath = "openapi.json"
            }

            // The service feed list at '/atom/service-list'
            get("service-list") {
                val urlBuilder = AtomUrlBuilder(requestBaseUrl(call, root))
                val request = ServiceFeedListRequest.fromCall(call)
                val serviceFeedList = dependencies.resolve<ServiceFeedProducer>().produceList(request, urlBuilder)
                if (serviceFeedList.entries.isEmpty()) {
                    call.respondText("No service feeds found.", ContentType.Text.Plain, HttpStatusCode.NotFound)
                    return@get
                }
                call.respondText(AtomBuilders.buildServiceFeedList(serviceFeedList), ContentType.parse(ATOM_CONTENT_TYPE))
            }.describe {
                description =
                    "The Atom feed listing all download services of the InGrid data space, optionally " +
                        "filtered by an InGrid query string. This corresponds to the " +
                        "'Get Service Feed List Operation' of the INSPIRE ATOM Download Service."
                parameters {
                    query("q") {
                        description = "An optional InGrid query string to restrict the listed download services."
                        schema = jsonSchema<String>()
                    }
                }
                responses {
                    HttpStatusCode.OK {
                        description = "The service feed list as Atom feed"
                    }
                }
            }

            // The service feed at '/atom/service/{uuid}'
            get("service/{uuid}") {
                val urlBuilder = AtomUrlBuilder(requestBaseUrl(call, root))
                val request = ServiceFeedRequest.fromCall(call)
                val serviceFeed = dependencies.resolve<ServiceFeedProducer>().produce(request, urlBuilder)
                if (serviceFeed == null) {
                    call.respondText(
                        "Service Feed not found: ${request.uuid}",
                        ContentType.Text.Plain,
                        HttpStatusCode.NotFound,
                    )
                    return@get
                }
                call.respondText(AtomBuilders.buildServiceFeed(serviceFeed), ContentType.parse(ATOM_CONTENT_TYPE))
            }.describe {
                description =
                    "The Atom feed of the download service with the given uuid, listing its coupled datasets " +
                        "with links to their dataset feeds. This corresponds to the " +
                        "'Get Service Feed Operation' of the INSPIRE ATOM Download Service."
                parameters {
                    path("uuid") {
                        description = "The uuid of the download service."
                        schema = jsonSchema<String>()
                    }
                    query("q") {
                        description = "An optional InGrid query string to restrict the listed datasets."
                        schema = jsonSchema<String>()
                    }
                }
                responses {
                    HttpStatusCode.OK {
                        description = "The service feed as Atom feed"
                    }
                    HttpStatusCode.NotFound {
                        description = "Service Feed not found"
                    }
                }
            }

            // The dataset feed at '/atom/dataset/{uuid}'
            get("dataset/{uuid}") {
                val producer = dependencies.resolve<DatasetFeedProducer>()
                handleDatasetFeed(call, redirectIfSingleLink = false, producer = producer)
            }.describe {
                description =
                    "The 'Dataset Feed' of a dataset of the download service with the given uuid, describing " +
                        "the downloadable files of the dataset. This corresponds to the " +
                        "'Describe Spatial Data Set Operation' of the INSPIRE ATOM Download Service."
                parameters {
                    path("uuid") {
                        description = "The uuid of the download service."
                        schema = jsonSchema<String>()
                    }
                    query("datasetUuid") {
                        description = "The uuid of the dataset."
                        schema = jsonSchema<String>()
                    }
                    query("spatial_dataset_identifier_code") {
                        description =
                            "The code part of the INSPIRE spatial dataset identifier, used when no 'datasetUuid' " +
                                "is given."
                        schema = jsonSchema<String>()
                    }
                    query("spatial_dataset_identifier_namespace") {
                        description = "The namespace part of the INSPIRE spatial dataset identifier."
                        schema = jsonSchema<String>()
                    }
                    query("crs") {
                        description = "The requested coordinate reference system."
                        schema = jsonSchema<String>()
                    }
                    query("language") {
                        description = "The requested language of the dataset."
                        schema = jsonSchema<String>()
                    }
                    query("detail") {
                        description = "Whether a link to the portal detail page shall be added ('true')."
                        schema = jsonSchema<Boolean>()
                    }
                }
                responses {
                    HttpStatusCode.OK {
                        description = "The dataset feed as Atom feed"
                    }
                    HttpStatusCode.NotFound {
                        description = "Dataset Feed not found"
                    }
                }
            }

            // The get-dataset endpoint at '/atom/get-dataset/{uuid}'
            get("get-dataset/{uuid}") {
                val producer = dependencies.resolve<DatasetFeedProducer>()
                handleDatasetFeed(call, redirectIfSingleLink = true, producer = producer)
            }.describe {
                description =
                    "The 'Get Spatial Data Set Operation' of the INSPIRE ATOM Download Service: redirects to " +
                        "the download link if the dataset has exactly one, otherwise returns an Atom feed " +
                        "with all download links."
                parameters {
                    path("uuid") {
                        description = "The uuid of the download service."
                        schema = jsonSchema<String>()
                    }
                    query("datasetUuid") {
                        description = "The uuid of the dataset."
                        schema = jsonSchema<String>()
                    }
                    query("spatial_dataset_identifier_code") {
                        description = "The code part of the INSPIRE spatial dataset identifier."
                        schema = jsonSchema<String>()
                    }
                    query("spatial_dataset_identifier_namespace") {
                        description = "The namespace part of the INSPIRE spatial dataset identifier."
                        schema = jsonSchema<String>()
                    }
                    query("crs") {
                        description = "The requested coordinate reference system."
                        schema = jsonSchema<String>()
                    }
                    query("language") {
                        description = "The requested language of the dataset."
                        schema = jsonSchema<String>()
                    }
                }
                responses {
                    HttpStatusCode.Found {
                        description = "Redirect to the single download link of the dataset"
                    }
                    HttpStatusCode.OK {
                        description = "The download links of the dataset as Atom feed"
                    }
                    HttpStatusCode.NotFound {
                        description = "Dataset not found"
                    }
                }
            }

            // The OpenSearch Description Document at '/atom/opensearch-description/{uuid}'
            get("opensearch-description/{uuid}") {
                val urlBuilder = AtomUrlBuilder(requestBaseUrl(call, root))
                val request = de.ingrid.ingridapi.atom.service.OpensearchDescriptionRequest.fromCall(call)
                val description = dependencies.resolve<OpensearchDescriptionProducer>().produce(request, urlBuilder)
                if (description == null) {
                    call.respondText(
                        "Download service not found: ${request.uuid}",
                        ContentType.Text.Plain,
                        HttpStatusCode.NotFound,
                    )
                    return@get
                }
                call.respondText(
                    AtomBuilders.buildOpensearchDescription(description),
                    ContentType.parse(OPENSEARCH_DESCRIPTION_CONTENT_TYPE),
                )
            }.describe {
                description =
                    "The OpenSearch Description Document of the download service with the given uuid, " +
                        "describing the ATOM download operations of this service."
                parameters {
                    path("uuid") {
                        description = "The uuid of the download service."
                        schema = jsonSchema<String>()
                    }
                }
                responses {
                    HttpStatusCode.OK {
                        description = "The OpenSearch Description Document"
                    }
                    HttpStatusCode.NotFound {
                        description = "Download service not found"
                    }
                }
            }
        }
    }
}

/**
 * Handles the dataset feed and get-dataset endpoints: both produce the dataset feed, but the
 * get-dataset endpoint redirects to the download link if the dataset has exactly one and
 * otherwise renders the feed of the download links instead of the full dataset feed.
 */
private suspend fun handleDatasetFeed(
    call: ApplicationCall,
    redirectIfSingleLink: Boolean,
    producer: DatasetFeedProducer,
) {
    val urlBuilder = AtomUrlBuilder(requestBaseUrl(call))
    val request = DatasetFeedRequest.fromCall(call)
    val datasetFeed = producer.produce(request, urlBuilder)
    if (datasetFeed == null) {
        call.respondText("Dataset not found.", ContentType.Text.Plain, HttpStatusCode.NotFound)
        return
    }

    // check if we only have one download link, if yes, redirect to the download link
    if (redirectIfSingleLink) {
        val entries = datasetFeed.entries
        if (entries.size == 1) {
            val links = entries.first().links
            if (links.size == 1) {
                call.respondRedirect(links.first().href)
                return
            }
        }
    }

    if (redirectIfSingleLink) {
        // if we have more than one download link, create an atom feed with all of them
        call.respondText(AtomBuilders.buildDataset(datasetFeed), ContentType.parse(ATOM_CONTENT_TYPE))
    } else {
        // the dataset feed describes the downloadable files of the dataset
        call.respondText(AtomBuilders.buildDatasetFeed(datasetFeed), ContentType.parse(ATOM_CONTENT_TYPE))
    }
}

/**
 * Serves the welcome file `index.html` of the ATOM-Feed-Client website, like the welcome file
 * handling of the Jetty ResourceHandler of the legacy implementation.
 */
private suspend fun serveWelcomeFile(call: ApplicationCall) {
    val index =
        Thread
            .currentThread()
            .contextClassLoader
            ?.getResource("static/index.html")
    if (index == null) {
        call.respondText("Not found", ContentType.Text.Plain, HttpStatusCode.NotFound)
        return
    }
    call.respondBytes(index.readBytes(), ContentType.Text.Html)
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
