package de.ingrid.ingridapi.ogc.records.items

import de.ingrid.ingridapi.core.services.IndexDocument
import de.ingrid.ingridapi.core.services.asSafeString
import io.github.oshai.kotlinlogging.KotlinLogging.logger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.apache.jena.datatypes.xsd.XSDDatatype
import org.apache.jena.rdf.model.Literal
import org.apache.jena.rdf.model.Model
import org.apache.jena.rdf.model.ModelFactory
import org.apache.jena.rdf.model.Resource
import org.apache.jena.vocabulary.DCTerms
import org.apache.jena.vocabulary.RDF
import org.apache.jena.vocabulary.RDFS
import java.io.StringReader
import java.net.URI
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime

internal object GeoDcatMapper {
    private const val TODO_PUBLISHER = "TODO: map the catalog publisher"
    private const val TODO_THEME = "TODO: map dcat:theme for non-open-data records"
    private val log = logger {}

    fun emptyModel(): Model = createModel()

    internal fun storedRdf(record: JsonObject): String? =
        when (val value = (record["exports"] as? JsonObject)?.get("rdf")) {
            is JsonPrimitive -> {
                value.takeIf { it.isString }?.contentOrNull?.let(::normalizeStoredRdf)
            }

            is JsonArray -> {
                value.firstNotNullOfOrNull { element ->
                    (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.let(::normalizeStoredRdf)
                }
            }

            else -> {
                null
            }
        }

    private fun normalizeStoredRdf(rdf: String): String? =
        rdf.trimStart { it == '\uFEFF' || it.isWhitespace() }.takeIf(String::isNotBlank)

    internal fun parseStoredRdf(
        rdf: String,
        baseUri: String,
    ): Model? {
        val normalizedRdf = normalizeStoredRdf(rdf) ?: return null
        val model = createModel()
        return try {
            model.read(StringReader(normalizedRdf), baseUri, "RDF/XML")
            model.takeUnless(Model::isEmpty)
        } catch (exception: Exception) {
            log.warn(exception) { "Unable to parse stored GeoDCAT RDF/XML at $baseUri; generating RDF instead" }
            null
        }
    }

    internal fun mergeStoredRdf(
        model: Model,
        stored: Model,
        catalogId: String,
        baseUrl: String,
        record: JsonObject,
        config: GeoDcatConfig,
    ) {
        val existingPrefixes = model.nsPrefixMap
        model.add(stored)
        existingPrefixes.forEach { (prefix, namespace) -> model.setNsPrefix(prefix, namespace) }
        stored.nsPrefixMap.forEach { (prefix, namespace) ->
            if (prefix !in existingPrefixes) {
                model.setNsPrefix(prefix, namespace)
            }
        }

        val catalogUri = "$baseUrl/ogc/records/collections/$catalogId"
        val catalog = addCatalogResource(model, catalogUri, catalogId, record, config)
        listOf(
            "Dataset" to "dataset",
            "DataService" to "service",
            "CatalogRecord" to "record",
        ).forEach { (type, property) ->
            val resourceType = model.createResource(GeoDcatVocabulary.DCAT + type)
            model.listResourcesWithProperty(RDF.type, resourceType).toList().forEach { subject ->
                catalog.addProperty(model.createProperty(GeoDcatVocabulary.DCAT + property), subject)
            }
        }
    }

    internal fun addPagedCollection(
        model: Model,
        itemsUrl: String,
        total: Long,
        limit: Int,
        offset: Int,
        bbox: String?,
    ) {
        model.setNsPrefix("hydra", GeoDcatVocabulary.HYDRA)
        val collection =
            model.createResource(buildPagingHref(itemsUrl, limit, offset, "geodcat", bbox))
        collection.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.HYDRA + "PagedCollection"))
        collection.addProperty(
            model.createProperty(GeoDcatVocabulary.HYDRA + "totalItems"),
            model.createTypedLiteral(total.toString(), XSDDatatype.XSDinteger),
        )
        collection.addProperty(
            model.createProperty(GeoDcatVocabulary.HYDRA + "itemsPerPage"),
            model.createTypedLiteral(limit.toString(), XSDDatatype.XSDinteger),
        )
        if (limit <= 0) return

        createPagingLinks(itemsUrl, total, limit, offset, "geodcat", bbox).forEach { link ->
            val propertyName =
                when (link.rel) {
                    "first" -> "firstPage"
                    "prev" -> "previousPage"
                    "next" -> "nextPage"
                    "last" -> "lastPage"
                    else -> null
                }
            propertyName?.let { property ->
                collection.addProperty(
                    model.createProperty(GeoDcatVocabulary.HYDRA + property),
                    model.createResource(link.href),
                )
            }
        }
    }

    fun map(
        record: JsonObject,
        catalogId: String,
        recordId: String,
        baseUrl: String,
        config: GeoDcatConfig = GeoDcatConfig(),
    ): Model {
        val model = createModel()
        val itemUri = "$baseUrl/ogc/records/collections/$catalogId/items/$recordId"
        val catalogUri = "$baseUrl/ogc/records/collections/$catalogId"
        val document = IndexDocument(record)
        val isService = document.string("ingrid.document_type").equals("InGridGeoService", ignoreCase = true)
        val resource = model.createResource(itemUri)
        val resourceType =
            if (isService) {
                model.createResource(GeoDcatVocabulary.DCAT + "DataService")
            } else {
                model.createResource(GeoDcatVocabulary.DCAT + "Dataset")
            }
        resource.addProperty(RDF.type, resourceType)
        if (!isService && config.contributorId.isNotBlank()) {
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCATDE + "contributorID"),
                model.createResource(config.contributorId),
            )
        }

        val title = document.title ?: recordId
        val description = document.description
        val language = document.string("metadata.language") ?: document.strings("language").firstOrNull()
        val languageTag = language?.takeIf(::isLanguageTag)
        val titleLiteral = languageTag?.let { model.createLiteral(title, it) } ?: model.createLiteral(title)
        resource.addProperty(DCTerms.title, titleLiteral)
        description?.let { value ->
            val literal = languageTag?.let { model.createLiteral(value, it) } ?: model.createLiteral(value)
            resource.addProperty(DCTerms.description, literal)
        }

        val identifier = document.id ?: recordId
        resource.addProperty(DCTerms.identifier, identifier)
        document.string("ingrid.datasource_identifier")?.let { code ->
            val admsIdentifier = model.createResource()
            admsIdentifier.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.ADMS + "Identifier"))
            admsIdentifier.addProperty(model.createProperty(GeoDcatVocabulary.SKOS + "notation"), code)
            resource.addProperty(model.createProperty(GeoDcatVocabulary.ADMS + "identifier"), admsIdentifier)
        }

        addMetadataDate(model, resource, DCTerms.issued, document.string("metadata.issued"))
        addMetadataDate(model, resource, DCTerms.modified, document.string("metadata.modified"))
        addMetadataDate(model, resource, DCTerms.created, document.string("metadata.created"))
        document.objects("temporal.data_temporal").forEach { temporal ->
            val dateType = temporal["date_type"].asSafeString().lowercase()
            val dateProperty =
                when (dateType) {
                    "publication", "issued" -> DCTerms.issued
                    "revision", "modified" -> DCTerms.modified
                    "creation", "created" -> DCTerms.created
                    else -> null
                }
            val date = temporal["date"].asSafeString()
            if (dateProperty != null && date.isNotBlank()) addMetadataDate(model, resource, dateProperty, date)
        }

        addJsonResourceType(model, resource, document, isService)
        addLanguage(model, resource, language)
        addJsonKeywords(model, resource, document)
        addJsonSpatial(model, resource, document)
        addJsonTemporal(model, resource, document)
        addJsonParties(model, resource, document)
        addJsonAccessRights(model, resource, document)
        addJsonMaintenanceFrequency(model, resource, document)
        addJsonProvenance(model, resource, document)
        addJsonConformity(model, resource, document)
        addJsonSpatialResolution(model, resource, document)
        addLandingPage(model, resource, itemUri)
        addJsonDistributions(model, resource, document, baseUrl)
        if (isService) addJsonServiceProperties(model, resource, document, itemUri, baseUrl)
        addJsonCatalog(model, catalogUri, catalogId, itemUri, resource, isService, language, document, config)
        if (!resource.hasProperty(model.createProperty(GeoDcatVocabulary.DCAT + "theme"))) {
            resource.addProperty(RDFS.comment, TODO_THEME)
        }
        return model
    }

    private fun addMetadataDate(
        model: Model,
        resource: Resource,
        property: org.apache.jena.rdf.model.Property,
        value: String?,
    ) {
        value?.let { typedDate(it)?.let { date -> resource.addProperty(property, date) } }
    }

    private fun addJsonResourceType(
        model: Model,
        resource: Resource,
        document: IndexDocument,
        isService: Boolean,
    ) {
        resource.addProperty(
            DCTerms.type,
            model.createResource(GeoDcatVocabulary.RESOURCE_TYPE_AUTHORITY + if (isService) "service" else "dataset"),
        )
        if (isService) {
            document.string("ingrid.service.type")?.let { serviceType ->
                resource.addProperty(
                    DCTerms.type,
                    model.createResource(
                        GeoDcatVocabulary.SPATIAL_SERVICE_TYPE_AUTHORITY + serviceType.substringAfterLast('/'),
                    ),
                )
            }
        }
    }

    private fun addJsonKeywords(
        model: Model,
        resource: Resource,
        document: IndexDocument,
    ) {
        val keywords = linkedSetOf<String>()
        val themes = linkedSetOf<String>()
        var hasHvd = false
        document.objects("keywords").forEach { keyword ->
            val term = keyword["term"].asSafeString()
            val identifier = keyword["id"].asSafeString()
            val source = keyword["source"].asSafeString()
            if (term.isNotBlank()) {
                val theme = themeCode(identifier.ifBlank { term })
                if (theme != null &&
                    (source.contains("theme", true) || source.contains("open data", true))
                ) {
                    themes.add(theme)
                } else {
                    keywords.add(term)
                }
            }
            val hvdUri = sequenceOf(identifier, term).firstOrNull { it.contains("data.europa.eu/bna/", true) }
            if (hvdUri != null) {
                hasHvd = true
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCATAP + "hvdCategory"),
                    model.createResource(hvdUri),
                )
            }
            if (source.contains("hvd", true)) hasHvd = true
        }
        keywords.forEach { resource.addProperty(model.createProperty(GeoDcatVocabulary.DCAT + "keyword"), it) }
        themes.forEach {
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "theme"),
                model.createResource(GeoDcatVocabulary.DATA_THEME_AUTHORITY + it),
            )
        }
        if (hasHvd) {
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCATAP + "applicableLegislation"),
                model.createResource(GeoDcatVocabulary.HVD_LEGISLATION),
            )
        }
    }

    private fun addJsonSpatial(
        model: Model,
        resource: Resource,
        document: IndexDocument,
    ) {
        document.objects("spatials").forEach { spatial ->
            val bbox = (spatial["bbox"] as? JsonArray)?.mapNotNull { it.asSafeString().toDoubleOrNull() }
            if (bbox?.size == 4) {
                val (west, south, east, north) = bbox
                val location = model.createResource()
                location.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.DCT + "Location"))
                val wkt = "POLYGON (($west $south, $west $north, $east $north, $east $south, $west $south))"
                location.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "bbox"),
                    model.createTypedLiteral(
                        wkt,
                        GeoDcatVocabulary.GEO + "wktLiteral",
                    ),
                )
                resource.addProperty(DCTerms.spatial, location)
            }
        }
        (
            document.strings("ingrid.regional_key") +
                document.objects("spatials").flatMap {
                    (it["regional_key"] as? JsonArray)
                        ?.map { value ->
                            value.asSafeString()
                        }.orEmpty()
                }
        ).distinct()
            .forEach { key ->
                val normalized = key.filter(Char::isDigit)
                if (normalized.isEmpty()) return@forEach
                resource.addProperty(
                    DCTerms.spatial,
                    model.createResource("http://dcat-ap.de/def/politicalGeocoding/regionalKey/$normalized"),
                )
                val level =
                    when {
                        normalized.length <= 2 -> "state"
                        normalized.length <= 5 -> "administrativeDistrict"
                        else -> "municipality"
                    }
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCATDE + "politicalGeocodingLevelURI"),
                    model.createResource("http://dcat-ap.de/def/politicalGeocoding/level/$level"),
                )
            }
    }

    private fun addJsonTemporal(
        model: Model,
        resource: Resource,
        document: IndexDocument,
    ) {
        document.objects("temporal.data_temporal").forEach { temporal ->
            val dateRange = temporal["date_range"] as? JsonObject
            if (dateRange == null) return@forEach
            val begin = dateRange?.get("gte").asSafeString().takeIf(String::isNotBlank)
            val end = dateRange?.get("lte").asSafeString().takeIf(String::isNotBlank)
            if (begin != null || end != null) {
                val period = model.createResource()
                period.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "PeriodOfTime"))
                begin?.let {
                    typedDate(it)?.let { date ->
                        period.addProperty(
                            model.createProperty(GeoDcatVocabulary.DCAT + "startDate"),
                            date,
                        )
                    }
                }
                end?.let {
                    typedDate(it)?.let { date ->
                        period.addProperty(
                            model.createProperty(GeoDcatVocabulary.DCAT + "endDate"),
                            date,
                        )
                    }
                }
                resource.addProperty(DCTerms.temporal, period)
            }
        }
    }

    private data class Party(
        val name: String,
        val individual: Boolean,
        val email: String? = null,
        val phone: String? = null,
        val url: String? = null,
        val role: String = "",
    )

    // TODO: the index schema does not tell whether a contact is a person or an organisation; all contacts are mapped as organisations
    private fun addJsonParties(
        model: Model,
        resource: Resource,
        document: IndexDocument,
    ) {
        val parties =
            document.objects("contacts").mapNotNull { contact ->
                val name = contact["name"].asSafeString().takeIf(String::isNotBlank) ?: return@mapNotNull null
                val role = contact["role"].asSafeString()
                val email = document.contactValue(contact, "email")
                val phone = document.contactValue(contact, "phone")
                val url = document.contactValue(contact, "website")
                Party(name, false, email, phone, url, role)
            }
        parties.filter { it.role.equals("pointOfContact", true) }.forEach { party ->
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "contactPoint"),
                contactPoint(model, party),
            )
        }
        parties.forEach { party ->
            val role = party.role.lowercase().filter(Char::isLetter)
            when (role) {
                "publisher" -> resource.addProperty(DCTerms.publisher, agent(model, party))
                "author" -> resource.addProperty(DCTerms.creator, agent(model, party))
                "owner" -> resource.addProperty(DCTerms.rightsHolder, agent(model, party))
            }
            GeoDcatVocabulary.partyProperties[role]?.let { property ->
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.GEODCATAP + property),
                    agent(model, party),
                )
            }
        }
        if (parties.none { it.role.equals("pointOfContact", true) }) {
            parties.firstOrNull()?.let {
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "contactPoint"),
                    contactPoint(model, it),
                )
            }
        }
        if (!resource.hasProperty(DCTerms.publisher)) {
            (
                parties.firstOrNull { it.role.equals("owner", true) }
                    ?: parties.firstOrNull { it.role.equals("pointOfContact", true) }
            )?.let {
                resource.addProperty(DCTerms.publisher, agent(model, it))
            }
        }
    }

    private fun addJsonAccessRights(
        model: Model,
        resource: Resource,
        document: IndexDocument,
    ) {
        // TODO: confirm the access-rights mapping of licenses with type accessConstraints
        val restrictions = licenseNames(document, "accessConstraints")
        val noLimitations =
            restrictions.any {
                it.contains(
                    "noLimitations",
                    true,
                ) || it.contains("no limitations", true)
            }
        val access =
            if (restrictions.isEmpty() || noLimitations ||
                restrictions.any { it.equals("public", true) }
            ) {
                "PUBLIC"
            } else {
                "RESTRICTED"
            }
        resource.addProperty(
            DCTerms.accessRights,
            model.createResource("http://publications.europa.eu/resource/authority/access-right/$access"),
        )
    }

    private fun addJsonMaintenanceFrequency(
        model: Model,
        resource: Resource,
        document: IndexDocument,
    ) {
        val frequency = document.string("temporal.maintenance_frequency") ?: return
        val code = GeoDcatVocabulary.frequencies[frequency.lowercase().filter(Char::isLetter)] ?: return
        resource.addProperty(
            DCTerms.accrualPeriodicity,
            model.createResource(GeoDcatVocabulary.FREQUENCY_AUTHORITY + code),
        )
    }

    private fun addJsonProvenance(
        model: Model,
        resource: Resource,
        document: IndexDocument,
    ) {
        document.string("ingrid.lineage.statement")?.takeIf(String::isNotBlank)?.let {
            resource.addProperty(DCTerms.provenance, it)
        }
    }

    private fun addJsonConformity(
        model: Model,
        resource: Resource,
        document: IndexDocument,
    ) {
        document.objects("ingrid.conformance_result").forEach { result ->
            val title = result["title"].asSafeString().ifBlank { result["specification"].asSafeString() }
            if (title.isNotBlank()) {
                val standard =
                    model.createResource().addProperty(
                        RDF.type,
                        model.createResource(GeoDcatVocabulary.DCT + "Standard"),
                    )
                standard.addProperty(DCTerms.title, title)
                resource.addProperty(DCTerms.conformsTo, standard)
            }
        }
        document.strings("crs").forEach { code ->
            val uri =
                when {
                    code.startsWith("http://") || code.startsWith("https://") -> code

                    code.contains(
                        "EPSG",
                        true,
                    ) -> "http://www.opengis.net/def/crs/EPSG/0/${code.substringAfterLast(':').filter(Char::isDigit)}"

                    else -> return@forEach
                }
            resource.addProperty(DCTerms.conformsTo, model.createResource(uri))
        }
    }

    private fun addJsonSpatialResolution(
        model: Model,
        resource: Resource,
        document: IndexDocument,
    ) {
        val resolution = document.string("ingrid.spatial_resolution_scale.resolution_ground") ?: return
        val property = model.createProperty(GeoDcatVocabulary.GEODCATAP + "spatialResolutionAsText")
        resource.addProperty(property, resolution)
    }

    private fun addJsonDistributions(
        model: Model,
        resource: Resource,
        document: IndexDocument,
        baseUrl: String,
    ) {
        val license =
            licenseItems(document, "useConstraints").firstOrNull()
                ?: licenseItems(document, "useLimitations").firstOrNull()
        document.objects("references").forEach { reference ->
            val type = reference["type"].asSafeString().lowercase()
            val typeUri = reference["type_ref_uri"].asSafeString().lowercase()
            val url = reference["url"].asSafeString().takeIf(String::isNotBlank) ?: return@forEach
            val isDownload =
                typeUri.endsWith("/2000/9990") || typeUri.endsWith("/9990") || type.contains("download") ||
                    type.contains("datendownload") ||
                    type.contains("9990")
            val isPage = type.contains("information") || type.contains("search") || type.contains("metadata")
            if (!isDownload && isPage) {
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.FOAF + "page"),
                    model.createResource(resolveUrl(url, baseUrl)),
                )
                return@forEach
            }
            if (!isDownload) return@forEach
            val distribution =
                model.createResource().addProperty(
                    RDF.type,
                    model.createResource(GeoDcatVocabulary.DCAT + "Distribution"),
                )
            val resolved = resolveUrl(url, baseUrl)
            distribution.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "accessURL"),
                model.createResource(resolved),
            )
            distribution.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "downloadURL"),
                model.createResource(resolved),
            )
            reference["title"]
                .asSafeString()
                .takeIf(
                    String::isNotBlank,
                )?.let { distribution.addProperty(DCTerms.title, it) }
            reference["explanation"].asSafeString().takeIf(String::isNotBlank)?.let {
                distribution.addProperty(DCTerms.description, it)
            }
            addFormat(
                model,
                distribution,
                reference["format"].asSafeString().ifBlank { url.substringAfterLast('.', "") },
            )
            license?.let { addJsonLicense(model, distribution, it) }
            resource.addProperty(model.createProperty(GeoDcatVocabulary.DCAT + "distribution"), distribution)
        }
    }

    private fun addJsonLicense(
        model: Model,
        distribution: Resource,
        license: JsonObject,
    ) {
        val uri =
            license["name_ref_uri"].asSafeString().takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: license["name"]
                    .asSafeString()
                    .takeIf(
                        String::isNotBlank,
                    )?.let { "http://dcat-ap.de/def/licenses/$it" }
                ?: return
        distribution.addProperty(DCTerms.license, model.createResource(uri))
        license["source"].asSafeString().takeIf(String::isNotBlank)?.let {
            distribution.addProperty(model.createProperty(GeoDcatVocabulary.DCATDE + "licenseAttributionByText"), it)
        }
    }

    private fun addJsonServiceProperties(
        model: Model,
        resource: Resource,
        document: IndexDocument,
        itemUri: String,
        baseUrl: String,
    ) {
        document.objects("ingrid.service.operations").forEach { operation ->
            val accessUrl = operation["access_url"].asSafeString().takeIf(String::isNotBlank) ?: return@forEach
            val resolved = resolveUrl(accessUrl, baseUrl)
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "endpointURL"),
                model.createResource(resolved),
            )
            val description = operation["description"].asSafeString().ifBlank { operation["name"].asSafeString() }
            if (description.isNotBlank()) {
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "endpointDescription"),
                    description,
                )
            }
        }
        document
            .objects("ingrid.cross_references")
            .filter { reference ->
                val type = reference["reference_type"].asSafeString()
                reference["direction"].asSafeString().equals("OUT", true) &&
                    (type.contains("3600") || type.contains("Gekoppelte Daten", true) || type.contains("9990"))
            }.forEach { reference ->
                val uuid = reference["uuid"].asSafeString().takeIf(String::isNotBlank) ?: return@forEach
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "servesDataset"),
                    model.createResource("${itemUri.substringBeforeLast('/')}/$uuid"),
                )
            }
    }

    private fun addJsonCatalog(
        model: Model,
        catalogUri: String,
        catalogId: String,
        itemUri: String,
        resource: Resource,
        isService: Boolean,
        language: String?,
        document: IndexDocument,
        config: GeoDcatConfig,
    ) {
        val catalog = addCatalogResource(model, catalogUri, catalogId, document.source, config)
        catalog.addProperty(
            model.createProperty(GeoDcatVocabulary.DCAT + if (isService) "service" else "dataset"),
            resource,
        )
        val catalogRecord = model.createResource("$itemUri#record")
        catalogRecord.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "CatalogRecord"))
        catalogRecord.addProperty(model.createProperty(GeoDcatVocabulary.FOAF + "primaryTopic"), resource)
        document.string("metadata.modified")?.let {
            typedDate(it)?.let { date ->
                catalogRecord.addProperty(DCTerms.modified, date)
            }
        }
        document.string("metadata.created")?.let {
            typedDate(it)?.let { date ->
                catalogRecord.addProperty(DCTerms.issued, date)
            }
        }
        language?.let { lang ->
            GeoDcatVocabulary.languages[lang.lowercase()]?.let { code ->
                catalogRecord.addProperty(
                    DCTerms.language,
                    model.createResource(GeoDcatVocabulary.LANGUAGE_AUTHORITY + code),
                )
            }
        }
        catalog.addProperty(model.createProperty(GeoDcatVocabulary.DCAT + "record"), catalogRecord)
    }

    private fun licenseItems(
        document: IndexDocument,
        type: String,
    ): List<JsonObject> =
        document
            .objects("ingrid.licenses")
            .filter { it["type"].asSafeString().equals(type, ignoreCase = true) }
            .flatMap { (it["items"] as? JsonArray)?.mapNotNull { item -> item as? JsonObject }.orEmpty() }

    private fun licenseNames(
        document: IndexDocument,
        type: String,
    ): List<String> = licenseItems(document, type).mapNotNull { it["name"].asSafeString().takeIf(String::isNotBlank) }

    private fun createModel(): Model =
        ModelFactory.createDefaultModel().apply {
            setNsPrefix("dcat", GeoDcatVocabulary.DCAT)
            setNsPrefix("dct", GeoDcatVocabulary.DCT)
            setNsPrefix("dcatde", GeoDcatVocabulary.DCATDE)
            setNsPrefix("dcatap", GeoDcatVocabulary.DCATAP)
            setNsPrefix("geodcatap", GeoDcatVocabulary.GEODCATAP)
            setNsPrefix("adms", GeoDcatVocabulary.ADMS)
            setNsPrefix("foaf", GeoDcatVocabulary.FOAF)
            setNsPrefix("vcard", GeoDcatVocabulary.VCARD)
            setNsPrefix("locn", GeoDcatVocabulary.LOCN)
            setNsPrefix("geo", GeoDcatVocabulary.GEO)
            setNsPrefix("skos", GeoDcatVocabulary.SKOS)
            setNsPrefix("prov", GeoDcatVocabulary.PROV)
            setNsPrefix("rdf", GeoDcatVocabulary.RDF)
            setNsPrefix("rdfs", GeoDcatVocabulary.RDFS)
        }

    private fun addLanguage(
        model: Model,
        resource: Resource,
        language: String?,
    ) {
        val code =
            language?.trim()?.lowercase()?.let { input ->
                GeoDcatVocabulary.languages[input] ?: input.takeIf { it.length == 3 }?.uppercase()
            } ?: return
        resource.addProperty(DCTerms.language, model.createResource(GeoDcatVocabulary.LANGUAGE_AUTHORITY + code))
    }

    private fun contactPoint(
        model: Model,
        party: Party,
    ): Resource =
        model.createResource().apply {
            addProperty(
                RDF.type,
                model.createResource(GeoDcatVocabulary.VCARD + if (party.individual) "Individual" else "Organization"),
            )
            addProperty(model.createProperty(GeoDcatVocabulary.VCARD + "fn"), party.name)
            party.email?.let {
                addProperty(
                    model.createProperty(GeoDcatVocabulary.VCARD + "hasEmail"),
                    model.createResource(asUri(it, "mailto:")),
                )
            }
            party.phone?.let {
                addProperty(
                    model.createProperty(GeoDcatVocabulary.VCARD + "hasTelephone"),
                    model.createResource(asUri(it, "tel:")),
                )
            }
            party.url?.let {
                addProperty(
                    model.createProperty(GeoDcatVocabulary.VCARD + "hasURL"),
                    model.createResource(it),
                )
            }
        }

    private fun agent(
        model: Model,
        party: Party,
    ): Resource =
        model.createResource().apply {
            addProperty(RDF.type, model.createResource(GeoDcatVocabulary.FOAF + "Agent"))
            addProperty(model.createProperty(GeoDcatVocabulary.FOAF + "name"), party.name)
            party.email?.let {
                addProperty(
                    model.createProperty(GeoDcatVocabulary.FOAF + "mbox"),
                    model.createResource(asUri(it, "mailto:")),
                )
            }
            party.url?.let {
                addProperty(
                    model.createProperty(GeoDcatVocabulary.FOAF + "homepage"),
                    model.createResource(it),
                )
            }
        }

    private fun addLandingPage(
        model: Model,
        resource: Resource,
        itemUri: String,
    ) {
        resource.addProperty(
            model.createProperty(GeoDcatVocabulary.DCAT + "landingPage"),
            model.createResource("$itemUri?f=html"),
        )
    }

    private fun addFormat(
        model: Model,
        distribution: Resource,
        profile: String?,
    ) {
        if (profile.isNullOrBlank()) return
        val token = profile.substringAfterLast('/').substringAfterLast('.').lowercase()
        val code = GeoDcatVocabulary.fileTypes[token] ?: return
        distribution.addProperty(DCTerms.format, model.createResource(GeoDcatVocabulary.FILE_TYPE_AUTHORITY + code))
    }

    private fun addCatalogResource(
        model: Model,
        catalogUri: String,
        catalogId: String,
        record: JsonObject,
        config: GeoDcatConfig,
    ): Resource {
        val catalog = model.createResource(catalogUri)
        catalog.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "Catalog"))
        val catalogTitle =
            config.catalogTitle.takeIf(String::isNotBlank)
                ?: ((record["metadata"] as? JsonObject)?.get("datasource") as? JsonObject)
                    ?.get("name")
                    .asSafeString()
                    .takeIf(String::isNotBlank)
                ?: catalogId
        catalog.addProperty(DCTerms.title, catalogTitle)
        catalog.addProperty(
            DCTerms.description,
            config.catalogDescription.takeIf(String::isNotBlank) ?: "TODO: add a catalog description",
        )
        val publisherName = config.catalogPublisherName.takeIf(String::isNotBlank)
        if (publisherName != null) {
            val publisherUri =
                config.catalogPublisherUrl.takeIf(String::isNotBlank)?.let { url ->
                    runCatching { URI(url) }.getOrNull()?.takeIf(URI::isAbsolute)?.toString()
                }
            val publisher = publisherUri?.let(model::createResource) ?: model.createResource()
            publisher.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.FOAF + "Agent"))
            publisher.addProperty(model.createProperty(GeoDcatVocabulary.FOAF + "name"), publisherName)
            publisherUri?.let {
                publisher.addProperty(
                    model.createProperty(GeoDcatVocabulary.FOAF + "homepage"),
                    model.createResource(it),
                )
            }
            catalog.addProperty(DCTerms.publisher, publisher)
        } else {
            catalog.addProperty(RDFS.comment, TODO_PUBLISHER)
        }
        return catalog
    }

    private fun typedDate(value: String): Literal? {
        val normalized = value.trim()
        if (normalized.isEmpty()) return null
        return runCatching {
            if ('T' !in normalized) {
                LocalDate.parse(normalized)
                ModelFactory.createDefaultModel().createTypedLiteral(normalized, XSDDatatype.XSDdate)
            } else {
                runCatching { OffsetDateTime.parse(normalized) }.getOrElse { LocalDateTime.parse(normalized) }
                ModelFactory.createDefaultModel().createTypedLiteral(normalized, XSDDatatype.XSDdateTime)
            }
        }.getOrNull()
    }

    private fun isLanguageTag(value: String): Boolean = value.matches(Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*"))

    private fun themeCode(value: String): String? {
        val candidate =
            value
                .substringAfterLast(
                    '/',
                ).substringAfterLast('#')
                .lowercase()
                .replace(Regex("[^a-z0-9_]+"), "")
        return GeoDcatVocabulary.dataThemes[candidate]
            ?: candidate.uppercase().takeIf { it in GeoDcatVocabulary.dataThemes.values }
    }

    private fun resolveUrl(
        value: String,
        baseUrl: String,
    ): String {
        val trimmed = value.trim()
        if (trimmed.startsWith("//")) return "http:$trimmed"
        if (trimmed.startsWith("/") && baseUrl.isNotBlank()) return baseUrl.trimEnd('/') + trimmed
        return if (trimmed.contains("://")) trimmed else "http://$trimmed"
    }

    private fun asUri(
        value: String,
        scheme: String,
    ): String = if (value.contains(":") || value.startsWith("http", true)) value else scheme + value
}
