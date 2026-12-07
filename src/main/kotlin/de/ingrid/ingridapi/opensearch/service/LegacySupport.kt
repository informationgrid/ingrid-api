package de.ingrid.ingridapi.opensearch.service

import de.ingrid.ingridapi.atom.service.IdfXml
import de.ingrid.ingridapi.core.services.asSafeString
import de.ingrid.ingridapi.core.services.getPath
import io.ktor.http.Parameters
import io.ktor.server.config.ApplicationConfig
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.StringWriter
import java.net.URLEncoder
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** Legacy query parameters still consumed by clients of ingrid-interface-search. */
data class LegacyParams(
    val georss: Boolean = false,
    val ingrid: Boolean = false,
    val detail: Boolean = false,
    val xml: Boolean = false,
    val timeoutMs: Int = 0,
    val docId: String? = null,
    val docUuid: String? = null,
    val altDocId: String? = null,
    val plugId: String? = null,
)

/** Settings used only by the legacy InGrid RSS extensions. */
data class LegacyConfig(
    val metadataAccessUrl: String = "",
)

/**
 * Compatibility behavior migrated from `de.ingrid.iface.opensearch.OpensearchServlet` in
 * ingrid-interface-search. Keep legacy parsing and output in this file so it can be removed as
 * one unit when the old clients are no longer supported:
 * 1. delete this file,
 * 2. remove the `--- LEGACY ---` call sites from `OpenSearchService`, `RssRenderer`, and `Routes.kt`,
 * 3. remove `opensearch.legacy` from `application.yaml` and the legacy parameter documentation.
 */
object LegacySupport {
    private const val GEO_RSS_NAMESPACE = "http://www.georss.org/georss"
    private const val MAX_TIMEOUT_MS = 60_000

    /** Parses the legacy query parameters. Only the integer value `1` activates boolean flags. */
    fun parse(parameters: Parameters): LegacyParams =
        LegacyParams(
            georss = parameters["georss"]?.toIntOrNull() == 1,
            ingrid = parameters["ingrid"]?.toIntOrNull() == 1,
            detail = parameters["detail"]?.toIntOrNull() == 1,
            xml = parameters["xml"]?.toIntOrNull() == 1,
            timeoutMs = parameters["t"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            docId = parameters["docid"],
            docUuid = parameters["docuuid"],
            altDocId = parameters["altdocid"],
            plugId = parameters["plugid"],
        )

    /** Reads the legacy metadata URL template from `ktor.opensearch.legacy`. */
    fun parseConfig(config: ApplicationConfig): LegacyConfig =
        LegacyConfig(
            metadataAccessUrl = config.propertyOrNull("ktor.opensearch.legacy.metadataAccessUrl")?.getString() ?: "",
        )

    /** Adds the legacy Elasticsearch timeout, capped at the original 60-second default maximum. */
    fun applyTimeout(
        query: JsonElement,
        params: LegacyParams,
    ): JsonElement {
        val timeoutMs = params.timeoutMs.coerceAtMost(MAX_TIMEOUT_MS)
        if (timeoutMs <= 0) return query
        val queryObject = query as? JsonObject ?: return query
        return JsonObject(queryObject + ("timeout" to JsonPrimitive("${timeoutMs}ms")))
    }

    /** The optional GeoRSS namespace declaration. */
    fun namespaceDeclarations(params: LegacyParams): String =
        if (params.georss) " xmlns:georss=\"$GEO_RSS_NAMESPACE\"" else ""

    /** Returns the old query-endpoint item URL when `xml=1`, otherwise `null`. */
    fun itemLink(
        params: LegacyParams,
        baseUrl: String,
        uuid: String,
        plugId: String?,
    ): String? {
        if (!params.xml) return null
        val query = "t01_object.obj_id:$uuid iplugs:\"${plugId.orEmpty()}\" ranking:score"
        return "${baseUrl.trimEnd('/')}/opensearch/query?q=${encodeQueryValue(query)}&docuuid=${encodeQueryValue(uuid)}"
    }

    /** Renders the legacy InGrid item fields when `ingrid=1`. */
    fun renderIngridElements(
        hit: OpenSearchHit,
        plugId: String?,
        params: LegacyParams,
        config: LegacyConfig,
        sb: StringBuilder,
    ) {
        if (params.ingrid) {
            appendElement(sb, "plugid", plugId)
            appendElement(sb, "docid", hit.source.getPath("docid").asSafeString())
            appendElement(sb, "altdocid", hit.source.getPath("altdocid").asSafeString())
            appendElement(sb, "provider", field(hit, "provider", "provider_id"))
            appendElement(sb, "providerName", field(hit, "provider_name", "provider.name"))
            appendElement(sb, "partner", field(hit, "partner", "partner_id"))
            appendElement(sb, "partnerName", field(hit, "partner_name", "partner.name"))
            appendElement(sb, "udk-class", field(hit, "udk_class", "udk.class"))
            appendElement(sb, "udk-addr-class", field(hit, "udk_addr_class", "udk.addr_class"))

            hit.source.getPath("capabilities_url").nonEmptyValues().firstOrNull()?.let {
                appendElement(sb, "wms-url", it)
            }

            val metadataUrl = config.metadataAccessUrl.takeIf(String::isNotEmpty)?.replace("{uuid}", hit.id)
            appendElement(sb, "iso-xml-url", metadataUrl)

            val timeValues =
                listOf(
                    field(hit, "t01_object.t1", "t1"),
                    field(hit, "t01_object.t2", "t2"),
                ).filter { it.isNotEmpty() && it != "99999999" }
            if (timeValues.isNotEmpty()) {
                appendElement(sb, "timeReference", timeValues.joinToString("/"))
            }
        }

        if (params.detail && !params.xml) {
            renderDetails(hit, sb)
        }
    }

    /** Renders GeoRSS bounding boxes and the feature name for `georss=1`. */
    fun renderGeoRss(
        hit: OpenSearchHit,
        sb: StringBuilder,
    ) {
        val coordinateValues = listOf("x1", "y1", "x2", "y2").map { hit.source.getPath(it).nonEmptyValues() }
        val bboxCount = coordinateValues.maxOfOrNull { it.size } ?: 0
        for (index in 0 until bboxCount) {
            val coordinateStrings = coordinateValues.map { it.getOrNull(index) }
            if (coordinateStrings.any { it == null }) continue
            val coordinates = coordinateStrings.map { it!!.toDoubleOrNull() }
            if (coordinates.any { it == null } || coordinates.filterNotNull().sum() == 0.0) continue
            sb.append("<georss:box>${coordinateStrings.joinToString(" ") { it.orEmpty() }}</georss:box>")
        }
        hit.source.getPath("location").nonEmptyValues().firstOrNull()?.let {
            sb.append("<georss:featurename>${xmlEscape(it)}</georss:featurename>")
        }
    }

    private fun renderDetails(
        hit: OpenSearchHit,
        sb: StringBuilder,
    ) {
        val idf = hit.source.getPath("idf").asSafeString()
        if (idf.isEmpty()) return
        val root =
            try {
                IdfXml.parse(idf).documentElement
            } catch (_: Exception) {
                return
            }
        val serialized =
            try {
                val transformerFactory = TransformerFactory.newInstance()
                transformerFactory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "")
                transformerFactory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "")
                val transformer = transformerFactory.newTransformer()
                transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes")
                transformer.setOutputProperty(OutputKeys.INDENT, "no")
                StringWriter().also { transformer.transform(DOMSource(root), StreamResult(it)) }.toString()
            } catch (_: Exception) {
                return
            }
        sb.append("<ingrid:details>").append(serialized).append("</ingrid:details>")
    }

    private fun field(
        hit: OpenSearchHit,
        vararg paths: String,
    ): String =
        paths
            .firstNotNullOfOrNull {
                hit.source
                    .getPath(it)
                    ?.asSafeString()
                    ?.takeIf(String::isNotEmpty)
            }.orEmpty()

    private fun appendElement(
        sb: StringBuilder,
        name: String,
        value: String?,
    ) {
        if (!value.isNullOrEmpty()) sb.append("<ingrid:$name>${xmlEscape(value)}</ingrid:$name>")
    }

    private fun JsonElement?.nonEmptyValues(): List<String> =
        when (this) {
            is JsonArray -> map { it.asSafeString() }.filter(String::isNotEmpty)
            null -> emptyList()
            else -> listOf(asSafeString()).filter(String::isNotEmpty)
        }

    private fun encodeQueryValue(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)

    private fun xmlEscape(value: String): String =
        value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
}
