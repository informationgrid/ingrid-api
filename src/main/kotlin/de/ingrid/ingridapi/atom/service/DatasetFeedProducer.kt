package de.ingrid.ingridapi.atom.service

import de.ingrid.ingridapi.atom.model.AtomAuthor
import de.ingrid.ingridapi.atom.model.AtomCategory
import de.ingrid.ingridapi.atom.model.AtomLink
import de.ingrid.ingridapi.atom.model.DatasetFeed
import de.ingrid.ingridapi.atom.model.DatasetFeedEntry
import de.ingrid.ingridapi.config.AppConfig
import de.ingrid.ingridapi.core.services.IndexDocument
import de.ingrid.ingridapi.core.services.asSafeString
import io.github.oshai.kotlinlogging.KotlinLogging.logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Produces the dataset feed (the Atom feed describing the downloadable files of a dataset).
 *
 * This is the migration of `de.ingrid.iface.atomDownloadService.DatasetFeedProducer`,
 * `de.ingrid.iface.atomDownloadService.DatasetFeedFactory` and
 * `de.ingrid.iface.atomDownloadService.DefaultDatasetFeedEntryProducer`.
 *
 * Deviation from the legacy implementation: datasets referenced by external CSW GetRecordById
 * URLs (coupled resources of external catalogs) are not fetched; the dataset is then reported
 * as not found.
 */
class DatasetFeedProducer(
    private val searchService: AtomSearchService,
    private val config: AppConfig,
) {
    private val log = logger {}

    private val httpClient =
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = config.atomUrlConnectTimeout.toLong()
                requestTimeoutMillis = config.atomUrlReadTimeout.toLong()
            }
        }

    /** Produces the dataset feed for the given request, or `null` if the dataset was not found. */
    suspend fun produce(
        request: DatasetFeedRequest,
        urlBuilder: AtomUrlBuilder,
    ): DatasetFeed? {
        log.debug { "Build dataset feed for dataset: $request" }

        val doc = findDatasetFeedDocument(request) ?: return null

        val uuid = doc.id
        val selfHref = urlBuilder.datasetFeed(request.serviceFeedUuid, uuid.orEmpty())

        val describedBy =
            listOf(
                AtomLink(
                    href = config.atomMetadataAccessUrl.replace("{uuid}", uuid.orEmpty()),
                    rel = "describedby",
                    type = "application/vnd.ogc.csw.GetRecordByIdResponse_xml",
                ),
            )

        val datasetFeed =
            DatasetFeed(
                uuid = uuid,
                title = doc.title,
                subTitle = doc.description,
                selfReferencingLink =
                    AtomUrlBuilder.feedLink(
                        href = selfHref,
                        rel = "self",
                    ),
                describedBy = describedBy,
                downloadServiceFeed =
                    AtomUrlBuilder.feedLink(
                        href = urlBuilder.serviceFeed(request.serviceFeedUuid),
                        rel = "up",
                        title = "The parent service feed document.",
                    ),
                identifier = selfHref,
                rights = extractUseLimitations(doc),
                updated = doc.string("metadata.modified"),
                author = extractAuthor(doc),
                entries = produceDatasetEntries(doc),
            )

        // add link to portal detail page if requested
        if (request.detail && config.atomMetadataDetailsUrl.isNotEmpty()) {
            val detailUrl = config.atomMetadataDetailsUrl
            return datasetFeed.copy(
                detailLink =
                    AtomLink(
                        rel = "detail",
                        href = "$detailUrl?docuuid=$uuid",
                        type = "html",
                    ),
            )
        }

        return datasetFeed
    }

    /**
     * Finds the index document of the requested dataset.
     *
     * This is the migration of `DatasetFeedFactory.getDatasetFeedDocument`, without the external
     * CSW GetRecordById support: when the `datasetUuid` parameter is a GetRecordById URL, the
     * dataset is reported as not found.
     */
    private suspend fun findDatasetFeedDocument(request: DatasetFeedRequest): IndexDocument? {
        val datasetUuid = request.datasetFeedUuid
        if (datasetUuid != null && datasetUuid.lowercase().contains("request=getrecordbyid")) {
            log.warn { "External CSW GetRecordById URLs are not supported, ignoring dataset: $datasetUuid" }
            return null
        }
        if (!datasetUuid.isNullOrEmpty()) {
            log.debug { "Found IGC dataset UUID: $datasetUuid" }
            return searchService.findDocumentByUuid(datasetUuid)
        }
        if (!request.spatialDatasetIdentifierCode.isNullOrEmpty()) {
            log.debug {
                "Searching dataset by spatial dataset identifier: " +
                    "${request.spatialDatasetIdentifierNamespace}/${request.spatialDatasetIdentifierCode}"
            }
            return searchService
                .findDatasetDocumentsBySpatialIdentifier(
                    code = request.spatialDatasetIdentifierCode,
                    namespace = request.spatialDatasetIdentifierNamespace,
                    crs = request.crs,
                    language = request.language,
                ).firstOrNull()
        }
        return null
    }

    /**
     * Extracts the use limitations of a metadata document (the rights of the dataset feed).
     * Only useLimitations are used and other restrictions are ignored (REDMINE-348).
     */
    private fun extractUseLimitations(doc: IndexDocument): String =
        licenseValues(doc, "useLimitations").joinToString("; ")

    private fun extractAuthor(doc: IndexDocument): AtomAuthor {
        val contact = doc.contact("pointOfContact")
        return AtomAuthor(
            name = contact?.get("name").asSafeString().takeIf(String::isNotBlank),
            email = doc.contactValue(contact, "email"),
        )
    }

    /**
     * Produces the dataset feed entries from the download links of the metadata document.
     *
     * This is the migration of `DefaultDatasetFeedEntryProducer.produce`.
     */
    internal suspend fun produceDatasetEntries(doc: IndexDocument): List<DatasetFeedEntry> {
        val results = mutableListOf<DatasetFeedEntry>()
        for (reference in doc.downloadReferences()) {
            val url = reference["url"].asSafeString().takeIf(String::isNotBlank) ?: continue
            val name = reference["title"].asSafeString().ifBlank { url }
            val type = MimeTypes.detect(url)

            if (type == "application/atom+xml") {
                // produce multiple entries by atom feeds or relative urls
                results.addAll(produceEntriesByAtomOrXml(url))
            } else {
                // produce a single entry by its type
                results.add(produceEntry(url, type, name, doc))
            }
        }
        return results
    }

    /** Creates a single dataset feed entry from a download link. */
    private fun produceEntry(
        url: String,
        type: String,
        name: String,
        doc: IndexDocument,
    ): DatasetFeedEntry {
        val entry =
            DatasetFeedEntry(
                title = name,
                links =
                    listOf(
                        AtomLink(
                            href = url,
                            type = type,
                            rel = "alternate",
                            title = name,
                        ),
                    ),
                id = url,
            )

        // set entry categories
        val categories = extractCategories(doc)
        return if (categories.isNotEmpty()) entry.copy(crs = categories) else entry
    }

    /** Extracts the reference systems of the document as categories. */
    private fun extractCategories(doc: IndexDocument): List<AtomCategory> =
        doc.strings("crs").map { crs ->
            val epsgNumber = extractEpsgCodeNumber(crs)
            AtomCategory(term = if (epsgNumber != null) "EPSG:$epsgNumber" else crs, label = crs)
        }

    private fun licenseValues(
        doc: IndexDocument,
        licenseType: String,
    ): List<String> =
        doc
            .objects("ingrid.licenses")
            .filter { it["type"].asSafeString().equals(licenseType, ignoreCase = true) }
            .flatMap { license ->
                (license["items"] as? JsonArray).orEmpty().mapNotNull { item ->
                    (item as? JsonObject)?.get("name")?.asSafeString()?.takeIf(String::isNotBlank)
                }
            }

    /**
     * The given url of an atom or xml document is recursively dissolved until the downloadable
     * entries are found. All entries are grouped in a list and returned.
     *
     * This is a special handling for atom or xml documents that have child atom(s) or xml(s).
     *
     * This is the migration of `DefaultDatasetFeedEntryProducer.produceEntriesByAtomOrXml`.
     */
    private suspend fun produceEntriesByAtomOrXml(url: String): List<DatasetFeedEntry> {
        val entries = mutableListOf<DatasetFeedEntry>()
        val urls = mutableListOf(url)

        // when a child atom or xml is found, it is added back to the urls for dissolving
        while (urls.isNotEmpty()) {
            val currentUrl = urls.removeAt(0)
            val doc = fetchXmlDocument(currentUrl) ?: continue

            val nodeList = doc.getElementsByTagName("entry")
            for (i in 0 until nodeList.length) {
                try {
                    val entryEl = nodeList.item(i) as? Element ?: continue
                    val linkEl = getLinkElByEntry(entryEl) ?: continue
                    val type = linkEl.getAttribute("type")
                    var href = linkEl.getAttribute("href")
                    if (isRelativePath(href)) href = getBaseUrl(currentUrl) + href

                    // check if entry is a child atom or xml
                    if (type == "application/atom+xml") {
                        // add url back to dissolving process
                        urls.add(href)
                        continue
                    }

                    // create downloadable entry
                    val title = getDownloadTitleByEntry(entryEl) ?: href

                    val categories =
                        entryEl.getElementsByTagName("category").let { catNodes ->
                            (0 until catNodes.length).mapNotNull { index ->
                                val catEl = catNodes.item(index) as? Element ?: return@mapNotNull null
                                AtomCategory(
                                    term = catEl.getAttribute("term").takeIf { it.isNotEmpty() },
                                    label = catEl.getAttribute("label").takeIf { it.isNotEmpty() },
                                )
                            }
                        }

                    entries.add(
                        DatasetFeedEntry(
                            title = title,
                            links =
                                listOf(
                                    AtomLink(
                                        href = href,
                                        rel = "alternate",
                                        type = type,
                                        title = title,
                                    ),
                                ),
                            id = href,
                            crs = categories,
                        ),
                    )
                } catch (ex: Exception) {
                    log.error(ex) { "Error processing entry of atom feed $currentUrl" }
                }
            }
        }
        return entries
    }

    /** Fetches an XML document from the given URL, or `null` on error. */
    private suspend fun fetchXmlDocument(url: String): Document? =
        try {
            val body = httpClient.get(url).bodyAsText()
            IdfXml.parse(body)
        } catch (ex: Exception) {
            log.warn { "Unable to obtain XML document from $url: ${ex.message}" }
            null
        }

    /**
     * Gets the download title of a given entry. The target attributes can be optional, the
     * title is therefore extracted by priority: title > link@title > id -> unknown.
     */
    private fun getDownloadTitleByEntry(entry: Element): String? {
        // get from title
        getValueFromFirstEntryByTag("title", entry)?.let { return it }

        // get from link
        val links = entry.getElementsByTagName("link")
        for (i in 0 until links.length) {
            val link = links.item(i) as? Element ?: continue
            val title = link.getAttribute("title")
            if (title.isNotEmpty()) return title
        }

        // get from id
        return getValueFromFirstEntryByTag("id", entry) ?: "unknown"
    }

    /** The value of the first element with the given tag inside the given element, or `null`. */
    private fun getValueFromFirstEntryByTag(
        tag: String,
        el: Element,
    ): String? {
        val tags = el.getElementsByTagName(tag)
        if (tags.length == 0) return null
        val text = tags.item(0)?.textContent ?: return null
        // remove cdata if present
        return text.replace("<![CDATA[", "").replace("]]>", "").takeIf { it.isNotEmpty() }
    }

    private fun getLinkElByEntry(nodeEl: Element): Element? {
        val links = nodeEl.getElementsByTagName("link")
        for (i in 0 until links.length) {
            val link = links.item(i) as? Element ?: continue
            val rel = link.getAttribute("rel")
            if (rel != "alternate") continue
            return link
        }
        return null
    }

    private fun isRelativePath(url: String): Boolean = !url.contains("http://") && !url.contains("https://")

    private fun getBaseUrl(url: String): String {
        val breakpoint = url.lastIndexOf("/")
        return if (breakpoint != -1) url.substring(0, breakpoint + 1) else url
    }
}
