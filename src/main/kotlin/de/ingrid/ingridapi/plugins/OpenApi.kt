package de.ingrid.ingridapi.plugins

import io.ktor.http.*
import io.ktor.openapi.*
import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.routing.openapi.*
import kotlinx.serialization.json.Json

/**
 * All routes at or below [basePath] (e.g. "/portal" or "/ogc/records").
 *
 * Used as the route source when generating a per-section OpenAPI specification. The static
 * content routes (e.g. the ATOM download client website) are excluded: the tailcard selector
 * of the Ktor static content routes renders as the path segment "(static-content)".
 */
internal fun Application.routesBelow(basePath: String): Sequence<Route> {
    val rootPath = deploymentRootPath()
    val normalizedBasePath = normalizePath(basePath)
    return routingRoot
        .descendants()
        .filter { route ->
            val routePath = normalizePath(route.path).removeRootPath(rootPath)
            routePath == normalizedBasePath || routePath.startsWith("$normalizedBasePath/")
        }.filterNot { it.path.contains("(static-content)") }
}

/**
 * OpenAPI document source that generates a JSON specification for all routes below [basePath].
 *
 * The specification is assembled at runtime from the routing tree, so it always reflects the
 * routes that are currently registered.
 */
internal fun Application.openApiSpecSource(basePath: String): OpenApiDocSource =
    OpenApiDocSource.Routing(
        contentType = ContentType.Application.Json,
        serializeModel = { document ->
            val rootPath = deploymentRootPath()
            val normalizedDocument =
                document.copy(
                    servers = rootPath.takeIf { it.isNotEmpty() }?.let { listOf(Server(url = it)) } ?: document.servers,
                    paths = document.paths.mapKeys { (path, _) -> normalizePath(path).removeRootPath(rootPath) },
                )
            Json.encodeToString(normalizedDocument)
        },
        routes = { routesBelow(basePath) },
    )

/**
 * Reads the OpenAPI document for all routes below [basePath] from the routing tree.
 */
internal fun Application.openApiDoc(
    basePath: String,
    info: OpenApiInfo,
): OpenApiDocSource.Text =
    requireNotNull(openApiSpecSource(basePath).read(this, OpenApiDoc(info = info))) {
        "Failed to generate OpenAPI specification for routes below '$basePath'"
    }

private fun Application.deploymentRootPath(): String =
    environment.config
        .propertyOrNull("ktor.deployment.rootPath")
        ?.getString()
        ?.trim('/')
        ?.takeIf { it.isNotEmpty() }
        ?.let { "/$it" } ?: ""

private fun normalizePath(path: String): String = "/${path.trim('/')}"

private fun String.removeRootPath(rootPath: String): String =
    if (rootPath.isNotEmpty() && (this == rootPath || startsWith("$rootPath/"))) {
        removePrefix(rootPath).ifEmpty { "/" }
    } else {
        this
    }
