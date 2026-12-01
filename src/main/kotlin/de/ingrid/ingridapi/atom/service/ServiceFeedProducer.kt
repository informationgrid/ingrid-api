package de.ingrid.ingridapi.atom.service

import de.ingrid.ingridapi.atom.model.AtomAuthor
import de.ingrid.ingridapi.atom.model.AtomCategory
import de.ingrid.ingridapi.atom.model.AtomLink
import de.ingrid.ingridapi.atom.model.ServiceFeed
import de.ingrid.ingridapi.atom.model.ServiceFeedEntry
import de.ingrid.ingridapi.atom.model.ServiceFeedList
import de.ingrid.ingridapi.config.AppConfig
import de.ingrid.ingridapi.core.services.IndexDocument
import de.ingrid.ingridapi.core.services.asSafeString
import io.github.oshai.kotlinlogging.KotlinLogging.logger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Produces the service feed (the Atom feed of a download service) and the service feed list
 * from the JSON metadata documents.
 *
 * This is the migration of `de.ingrid.iface.atomDownloadService.ServiceFeedProducer`,
 * `de.ingrid.iface.util.ServiceFeedUtils` and
 * `de.ingrid.iface.atomDownloadService.IGCCoupledResourcesServiceFeedEntryProducer`.
 *
 * The `CSWGetRecordByIdServiceFeedEntryProducer` of the legacy implementation resolves coupled
 * resources by fetching external CSW GetRecordById documents; this is not part of this
 * migration, only coupled resources available in the index are listed.
 */
class ServiceFeedProducer(
    private val searchService: AtomSearchService,
    private val config: AppConfig,
) {
    private val log = logger {}


    /** Produces the service feed for the given download service, or `null` if it does not exist. */
    suspend fun produce(
        request: ServiceFeedRequest,
        urlBuilder: AtomUrlBuilder,
    ): ServiceFeed? {
        log.debug { "Build service feed from IGC resource for service: ${request.uuid}" }
        val indexDoc = searchService.findDocumentByUuid(request.uuid) ?: return null

        val serviceFeed = createFromIndex(indexDoc, urlBuilder)

        // collect the entries from all entry producers
        val entryList = mutableListOf<ServiceFeedEntry>()
        entryList.addAll(produceIgcCoupledResources(indexDoc, serviceFeed, request, urlBuilder))

        // filter duplicate entries (coming from possibly external references that link to local ones)
        val uuids = mutableSetOf<String>()
        val uniqueEntries =
            entryList.filter { entry ->
                val uuid = entry.uuid
                uuid != null && uuids.add(uuid)
            }

        return serviceFeed.copy(entries = uniqueEntries)
    }

    /** Produces the service feed list for all download services matching the query. */
    suspend fun produceList(
        request: ServiceFeedListRequest,
        urlBuilder: AtomUrlBuilder,
    ): ServiceFeedList {
        log.debug { "Build service feed list for query: ${request.query}" }
        val documents = searchService.findDownloadServiceDocuments(request.query)
        val entries =
            documents.mapNotNull { indexDoc ->
                createFromIndex(indexDoc, urlBuilder)
            }
        val selfLink =
            AtomLink(
                href = urlBuilder.serviceFeedList(request.query),
                rel = "self",
                type = "application/atom+xml",
                hrefLang = "de",
                title = "Feed containing the service list",
            )
        return ServiceFeedList(selfReferencingLink = selfLink, entries = entries)
    }

    /**
     * Creates a service feed from the given index document.
     */
    internal fun createFromIndex(
        indexDoc: IndexDocument,
        urlBuilder: AtomUrlBuilder,
    ): ServiceFeed {
        val uuid = indexDoc.id
        val selfHref = urlBuilder.serviceFeed(uuid.orEmpty())

        return ServiceFeed(
            uuid = uuid,
            title = indexDoc.title,
            subTitle = indexDoc.description,
            updated = indexDoc.string("metadata.modified"),
            copyright = licenseValues(indexDoc, "accessConstraints").joinToString("; "),
            metadataAccessUrl =
                AtomLink(
                    href = config.atomMetadataAccessUrl.replace("{uuid}", uuid.orEmpty()),
                    rel = "describedby",
                    type = "application/vnd.ogc.csw.GetRecordByIdResponse_xml",
                ),
            selfReferencingLink =
                AtomUrlBuilder.feedLink(
                    href = selfHref,
                    rel = "self",
                    title = "Feed containing the dataset (in one or more downloadable formats)",
                ),
            openSearchDefinitionLink =
                AtomLink(
                    href = urlBuilder.opensearchDescription(uuid.orEmpty()),
                    rel = "search",
                    type = "application/opensearchdescription+xml",
                    hrefLang = "de",
                    title = "Open Search Description",
                ),
            identifier = selfHref,
            author = extractAuthor(indexDoc),
        )
    }

    /**
     * Produces the service feed entries for the coupled resources of a download service that are
     * available in the index.
     *
     * This is the migration of `IGCCoupledResourcesServiceFeedEntryProducer.produce`.
     */
    internal suspend fun produceIgcCoupledResources(
        indexDoc: IndexDocument,
        serviceFeed: ServiceFeed,
        request: ServiceFeedRequest,
        urlBuilder: AtomUrlBuilder,
    ): List<ServiceFeedEntry> {
        val coupledUuids =
            indexDoc
                .objects("ingrid.cross_references")
                .filter { crossReference ->
                    val type = crossReference["reference_type"].asSafeString()
                    crossReference["direction"].asSafeString().equals("OUT", ignoreCase = true) &&
                        (
                            type.contains("3600") || type.contains("Gekoppelte Daten", ignoreCase = true) ||
                                type.contains(
                                    "9990",
                                )
                        )
                }.mapNotNull { it["uuid"].asSafeString().takeIf(String::isNotBlank) }
                .distinct()
        log.debug { "Coupled resources found: ${coupledUuids.size}" }
        if (coupledUuids.isEmpty()) return emptyList()

        val documents = searchService.findCoupledResourceDocuments(coupledUuids, request.query)
        val entryList = mutableListOf<ServiceFeedEntry>()
        val processedUuids = mutableListOf<String>()

        for (doc in documents) {
            val uuid = doc.id
            if (uuid == null) {
                log.error { "Dataset did not have a record id" }
                continue
            }
            // do not process data with identical uuids (filter duplicates)
            if (processedUuids.contains(uuid)) {
                log.debug { "Found duplicate Record. Duplicate ID: '$uuid'." }
                continue
            }
            processedUuids.add(uuid)

            // check for data sets without data download links
            if (doc.downloadReferences().isEmpty()) {
                log.debug { "No Download Data Links found in coupled resource: $uuid" }
                continue
            }

            entryList.add(createEntry(doc, uuid, serviceFeed.uuid, urlBuilder))
        }
        return entryList
    }

    /** Creates a service feed entry from the JSON fields of a coupled resource. */
    private fun createEntry(
        doc: IndexDocument,
        uuid: String,
        serviceFeedUuid: String?,
        urlBuilder: AtomUrlBuilder,
    ): ServiceFeedEntry {
        val datasetFeedHref = urlBuilder.datasetFeed(serviceFeedUuid.orEmpty(), uuid)
        return ServiceFeedEntry(
            uuid = uuid,
            title = doc.title,
            summary = doc.description,
            datasetMetadataRecord =
                AtomLink(
                    href = config.atomMetadataAccessUrl.replace("{uuid}", uuid),
                    rel = "describedby",
                    type = "application/vnd.ogc.csw.GetRecordByIdResponse_xml",
                ),
            datasetFeed =
                AtomUrlBuilder.feedLink(
                    href = datasetFeedHref,
                    rel = "alternate",
                ),
            datasetIdentifier = datasetFeedHref,
            updated = doc.string("metadata.modified"),
            rights = licenseValues(doc, "useLimitations").joinToString("; "),
            author = extractAuthor(doc),
            polygon = enclosingBboxAsPolygon(doc),
            crs = extractReferenceSystems(doc),
        ).let { entry -> extractSpatialDatasetIdentifier(doc.string("ingrid.datasource_identifier"), entry) }
    }

    private fun extractSpatialDatasetIdentifier(
        identifier: String?,
        entry: ServiceFeedEntry,
    ): ServiceFeedEntry {
        var codeValue = identifier ?: return entry
        if (codeValue.endsWith("/")) {
            codeValue = codeValue.substring(0, codeValue.length - 1)
        }
        val lastSlash = codeValue.lastIndexOf('/')
        return if (lastSlash >= 0) {
            entry.copy(
                spatialDatasetIdentifierNamespace = codeValue.substring(0, lastSlash),
                spatialDatasetIdentifierCode = codeValue.substring(lastSlash + 1),
            )
        } else {
            entry.copy(spatialDatasetIdentifierCode = codeValue)
        }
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

    private fun extractAuthor(doc: IndexDocument): AtomAuthor {
        val contact = doc.contact("pointOfContact")
        return AtomAuthor(
            name = contact?.get("name").asSafeString().takeIf(String::isNotBlank),
            email = doc.contactValue(contact, "email"),
        )
    }

    private fun extractReferenceSystems(doc: IndexDocument): List<AtomCategory> =
        doc.strings("crs").map { crs ->
            val epsgNumber = extractEpsgCodeNumber(crs)
            AtomCategory(term = if (epsgNumber != null) "EPSG:$epsgNumber" else crs, label = crs)
        }

    private fun enclosingBboxAsPolygon(doc: IndexDocument): List<Double> {
        val (west, south, east, north) = doc.enclosingBbox() ?: return emptyList()
        return if (west == east && south == north) {
            listOf(south, west)
        } else {
            listOf(south, west, north, west, north, east, south, east, south, west)
        }
    }
}
