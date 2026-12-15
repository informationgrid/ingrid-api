package de.ingrid.ingridapi.ogc.records.items

import de.ingrid.ingridapi.atom.service.IdfXml
import de.ingrid.ingridapi.core.services.asSafeString
import de.ingrid.ingridapi.core.services.getPath
import io.github.oshai.kotlinlogging.KotlinLogging.logger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.apache.jena.datatypes.xsd.XSDDatatype
import org.apache.jena.rdf.model.Literal
import org.apache.jena.rdf.model.Model
import org.apache.jena.rdf.model.ModelFactory
import org.apache.jena.rdf.model.Resource
import org.apache.jena.rdf.model.ResourceFactory
import org.apache.jena.vocabulary.DCTerms
import org.apache.jena.vocabulary.RDF
import org.apache.jena.vocabulary.RDFS
import org.w3c.dom.Node
import java.io.StringReader
import java.net.URI
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.Year
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object GeoDcatMapper {
    private val log = logger {}

    fun emptyModel(): Model = createModel()

    internal fun storedRdf(record: JsonObject): String? =
        when (val value = record["rdf"]) {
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
        format: String? = "geodcat",
    ) {
        model.setNsPrefix("hydra", GeoDcatVocabulary.HYDRA)
        val collection =
            model.createResource(buildPagingHref(itemsUrl, limit, offset, format, bbox))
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

        createPagingLinks(itemsUrl, total, limit, offset, format, bbox).forEach { link ->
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
        val idf =
            record["idf"].asSafeString().takeIf(String::isNotBlank)?.let { xml ->
                runCatching { IdfXml.parse(xml) }.getOrNull()
            }
        val isService =
            first(
                record,
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:hierarchyLevel/gmd:MD_ScopeCode/@codeListValue",
                "hierarchyLevel",
                "obj_class",
                "t01_object.obj_class",
            )?.let { it.equals("service", true) || it == "3" } == true
        val resource = model.createResource(itemUri)
        val resourceType =
            if (isService) {
                model.createResource(GeoDcatVocabulary.DCAT + "DataService")
            } else {
                model.createResource(GeoDcatVocabulary.DCAT + "Dataset")
            }
        resource.addProperty(RDF.type, resourceType)
        resource.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "Resource"))
        if (!isService && config.contributorId.isNotBlank()) {
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCATDE + "contributorID"),
                model.createResource(config.contributorId),
            )
        }

        val title =
            first(
                record,
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:citation/gmd:CI_Citation/gmd:title/gco:CharacterString",
                "title",
            ) ?: recordId
        val description =
            first(
                record,
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:abstract/gco:CharacterString",
                "description",
                "summary",
            )
        val language =
            first(
                record,
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:language/gco:CharacterString",
                "lang",
            )
        val languageTag = language?.let(::languageTag)
        val titleLiteral = languageTag?.let { model.createLiteral(title, it) } ?: model.createLiteral(title)
        resource.addProperty(DCTerms.title, titleLiteral)
        description?.let { value ->
            val literal = languageTag?.let { model.createLiteral(value, it) } ?: model.createLiteral(value)
            resource.addProperty(DCTerms.description, literal)
        }

        val identifier =
            first(
                record,
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:fileIdentifier/gco:CharacterString",
                "obj_uuid",
                "addr_uuid",
            ) ?: recordId
        resource.addProperty(DCTerms.identifier, identifier)
        citationIdentifier(idf)?.let { code ->
            val admsIdentifier = model.createResource()
            admsIdentifier.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.ADMS + "Identifier"))
            admsIdentifier.addProperty(model.createProperty(GeoDcatVocabulary.SKOS + "notation"), code)
            resource.addProperty(model.createProperty(GeoDcatVocabulary.ADMS + "identifier"), admsIdentifier)
        }

        val dateNodes =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:citation/gmd:CI_Citation/gmd:date/gmd:CI_Date",
            )
        dateNodes.forEach { dateNode ->
            val dateType = IdfXml.getString(dateNode, "gmd:dateType/gmd:CI_DateTypeCode/@codeListValue").orEmpty()
            val value =
                IdfXml.getString(dateNode, "gmd:date/gco:Date")
                    ?: IdfXml.getString(dateNode, "gmd:date/gco:DateTime")
                    ?: return@forEach
            typedDate(value)?.let { date ->
                when (dateType.lowercase()) {
                    "publication" -> resource.addProperty(DCTerms.issued, date)
                    "revision" -> resource.addProperty(DCTerms.modified, date)
                    "creation" -> resource.addProperty(DCTerms.created, date)
                }
            }
        }
        if (!resource.hasProperty(DCTerms.modified)) {
            first(record, idf, "", "modified")?.let {
                typedDate(it)?.let { date ->
                    resource.addProperty(DCTerms.modified, date)
                }
            }
        }
        if (!resource.hasProperty(DCTerms.created)) {
            first(record, idf, "", "created")?.let {
                typedDate(it)?.let { date ->
                    resource.addProperty(DCTerms.created, date)
                }
            }
        }

        addResourceType(model, resource, record, isService, idf)
        addLanguage(model, resource, language)
        addKeywords(model, resource, record, idf)
        addHvd(model, resource, record, idf)
        addSpatial(model, resource, record, idf)
        addTemporal(model, resource, idf)
        addParties(model, resource, record, idf)
        addAccessRights(model, resource, idf)
        addMaintenanceFrequency(model, resource, record, idf)
        addProvenance(model, resource, record, idf)
        addConformity(model, resource, idf)
        addSpatialResolution(model, resource, record, idf)
        addLandingPage(model, resource, itemUri)
        addDistributions(model, resource, record, idf, baseUrl, isService)
        if (isService) addServiceProperties(model, resource, record, idf, itemUri, baseUrl)
        addCatalog(model, catalogUri, catalogId, itemUri, resource, isService, language, record, idf, config)
        return model
    }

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

    private fun addResourceType(
        model: Model,
        resource: Resource,
        record: JsonObject,
        isService: Boolean,
        idf: org.w3c.dom.Document?,
    ) {
        resource.addProperty(
            DCTerms.type,
            model.createResource(GeoDcatVocabulary.RESOURCE_TYPE_AUTHORITY + if (isService) "service" else "dataset"),
        )
        if (isService) {
            val serviceType =
                first(
                    record,
                    idf,
                    "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/srv:SV_ServiceIdentification/srv:serviceType/gco:LocalName",
                    "serviceType",
                )
            serviceType?.let {
                resource.addProperty(
                    DCTerms.type,
                    model.createResource(GeoDcatVocabulary.SPATIAL_SERVICE_TYPE_AUTHORITY + it.substringAfterLast('/')),
                )
            }
        }
    }

    private fun addLanguage(
        model: Model,
        resource: Resource,
        language: String?,
    ) {
        val code = language?.let(::euLanguageCode) ?: return
        resource.addProperty(DCTerms.language, model.createResource(GeoDcatVocabulary.LANGUAGE_AUTHORITY + code))
    }

    private fun addKeywords(
        model: Model,
        resource: Resource,
        record: JsonObject,
        idf: org.w3c.dom.Document?,
    ) {
        val keywordNodes =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:descriptiveKeywords/gmd:MD_Keywords/gmd:keyword",
            )
        val topicCategories =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:topicCategory/gmd:MD_TopicCategoryCode",
            ).map { it.textContent }
        val keywords = linkedSetOf<String>()
        val themes = linkedSetOf<String>()
        keywordNodes.forEach { node ->
            val label = node.textContent.trim()
            val anchor = anchorHref(node).orEmpty()
            val thesaurus =
                IdfXml
                    .getString(
                        node.parentNode,
                        "gmd:thesaurusName/gmd:CI_Citation/gmd:title/gco:CharacterString",
                    ).orEmpty()
            val code = themeCode(anchor.ifEmpty { label })
            if ((
                    anchor.contains("data-theme", true) || thesaurus.contains("open data", true) ||
                        thesaurus.contains("data theme", true)
                ) &&
                code != null
            ) {
                themes.add(code)
            } else if (label.isNotBlank()) {
                keywords.add(label)
            }
            if (anchor.contains("data.europa.eu/bna/", true)) {
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCATAP + "hvdCategory"),
                    model.createResource(anchor),
                )
            }
        }
        flatValues(record, "keyword", "keywords", "subject").forEach { value ->
            val theme = themeCode(value)
            if (theme != null && isOpenDataKeyword(idf, value)) themes.add(theme) else keywords.add(value)
        }
        themes.addAll(ThemeMapper.mapThemes(topicCategories, keywords.toList()))
        keywords.filter(String::isNotBlank).forEach {
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "keyword"),
                it,
            )
        }
        themes.forEach {
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "theme"),
                model.createResource(GeoDcatVocabulary.DATA_THEME_AUTHORITY + it),
            )
        }
    }

    private fun addHvd(
        model: Model,
        resource: Resource,
        record: JsonObject,
        idf: org.w3c.dom.Document?,
    ) {
        val isHvd = flatValues(record, "is_hvd", "hvd").any { it.equals("true", true) || it.equals("1") }
        val anchors =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:descriptiveKeywords/gmd:MD_Keywords/gmd:keyword",
            ).mapNotNull(::anchorHref)
                .filter { it.contains("data.europa.eu/bna/", true) }
        anchors.distinct().forEach {
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCATAP + "hvdCategory"),
                model.createResource(it),
            )
        }
        if (isHvd || anchors.isNotEmpty()) {
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCATAP + "applicableLegislation"),
                model.createResource(GeoDcatVocabulary.HVD_LEGISLATION),
            )
        }
    }

    private fun addSpatial(
        model: Model,
        resource: Resource,
        record: JsonObject,
        idf: org.w3c.dom.Document?,
    ) {
        val bboxNodes =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:extent/gmd:EX_Extent/gmd:geographicElement/gmd:EX_GeographicBoundingBox",
            )
        bboxNodes.forEach { bbox ->
            val west = IdfXml.getString(bbox, "gmd:westBoundLongitude/gco:Decimal")?.toDoubleOrNull()
            val east = IdfXml.getString(bbox, "gmd:eastBoundLongitude/gco:Decimal")?.toDoubleOrNull()
            val south = IdfXml.getString(bbox, "gmd:southBoundLatitude/gco:Decimal")?.toDoubleOrNull()
            val north = IdfXml.getString(bbox, "gmd:northBoundLatitude/gco:Decimal")?.toDoubleOrNull()
            if (west != null && east != null && south != null && north != null) {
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
        val regionKeys = flatValues(record, "regionKey", "region_key", "regionKey.keyword")
        regionKeys.forEach { key ->
            val normalized = key.filter(Char::isDigit)
            if (normalized.isEmpty()) return@forEach
            val location = model.createResource("http://dcat-ap.de/def/politicalGeocoding/regionalKey/$normalized")
            resource.addProperty(model.createProperty(GeoDcatVocabulary.DCATDE + "politicalGeocodingURI"), location)
            val level =
                when {
                    normalized.length <= 2 -> "state"
                    normalized.length <= 5 -> "administrativeDistrict"
                    else -> "municipality"
                }
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCATDE + "politicalGeocodingLevelURI"),
                model.createResource("http://dcat-ap.de/def/politicalGeocoding/Level/$level"),
            )
        }
    }

    private fun addTemporal(
        model: Model,
        resource: Resource,
        idf: org.w3c.dom.Document?,
    ) {
        val temporalNodes =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/*[local-name()='extent']/gmd:EX_Extent/gmd:temporalElement/*/gmd:extent/*[local-name()='TimePeriod' or local-name()='TimeInstant']",
            )
        temporalNodes.forEach { temporal ->
            val isInstant = temporal.localName == "TimeInstant"
            val startDate =
                temporalPosition(temporal, if (isInstant) "timePosition" else "begin")
                    ?.let(::typedDate)
            val endDate =
                if (isInstant) {
                    startDate
                } else {
                    temporalPosition(temporal, "end")?.let(::typedDate)
                }
            if (startDate != null || endDate != null) {
                val period = model.createResource()
                period.addProperty(RDF.type, DCTerms.PeriodOfTime)
                startDate?.let { period.addProperty(model.createProperty(GeoDcatVocabulary.DCAT + "startDate"), it) }
                endDate?.let { period.addProperty(model.createProperty(GeoDcatVocabulary.DCAT + "endDate"), it) }
                resource.addProperty(DCTerms.temporal, period)
            }
        }
    }

    private fun temporalPosition(
        temporal: Node,
        position: String,
    ): String? {
        val positionNode =
            if (position == "timePosition") {
                childNode(temporal, position)
            } else {
                childNode(temporal, "${position}Position")
                    ?: childNode(temporal, position)
                        ?.let { beginOrEnd ->
                            childNode(beginOrEnd, "TimeInstant")?.let { instant ->
                                childNode(instant, "timePosition")
                            }
                        }
        }
        return positionNode?.textContent?.takeUnless {
            it.isBlank() || it.equals("unknown", true) || it.equals("now", true)
        }
    }

    private fun childNode(
        node: Node,
        localName: String,
    ): Node? {
        val children = node.childNodes
        return (0 until children.length)
            .mapNotNull(children::item)
            .firstOrNull { child ->
                child.localName == localName || child.nodeName.substringAfter(':') == localName
            }
    }

    private data class Party(
        val organisation: String? = null,
        val individualName: String? = null,
        val position: String? = null,
        val emails: List<String> = emptyList(),
        val phones: List<String> = emptyList(),
        val url: String? = null,
        val street: String? = null,
        val city: String? = null,
        val postalCode: String? = null,
        val region: String? = null,
        val country: String? = null,
        val role: String = "",
    ) {
        val name: String
            get() = organisation ?: individualName ?: position.orEmpty()
    }

    private fun addParties(
        model: Model,
        resource: Resource,
        record: JsonObject,
        idf: org.w3c.dom.Document?,
    ) {
        val parties =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:pointOfContact/gmd:CI_ResponsibleParty",
            ) +
                nodes(
                    idf,
                    "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:citation/gmd:CI_Citation/gmd:citedResponsibleParty/gmd:CI_ResponsibleParty",
                )
        val parsedParties = parties.mapNotNull(::partyFromNode)
        parsedParties.filter { it.role.equals("pointOfContact", true) }.forEach { party ->
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "contactPoint"),
                contactPoint(model, party),
            )
        }
        parsedParties.forEach { party ->
            val role = party.role.lowercase().filter(Char::isLetter)
            when (role) {
                "publisher" -> resource.addProperty(DCTerms.publisher, agent(model, party))
                "author" -> resource.addProperty(DCTerms.creator, agent(model, party))
                "owner" -> resource.addProperty(DCTerms.rightsHolder, agent(model, party))
            }
            GeoDcatVocabulary.partyProperties[role]?.let { property ->
                resource.addProperty(model.createProperty(GeoDcatVocabulary.GEODCATAP + property), agent(model, party))
            }
        }
        if (parsedParties.none { it.role.equals("pointOfContact", true) }) {
            flatParty(record, "pointOfContact")?.let { party ->
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "contactPoint"),
                    contactPoint(model, party),
                )
            }
        }
        if (!resource.hasProperty(DCTerms.publisher)) {
            val fallback =
                parsedParties.firstOrNull { it.role.equals("owner", true) }
                    ?: parsedParties.firstOrNull { it.role.equals("pointOfContact", true) }
            val party = fallback ?: flatParty(record, "publisher")
            if (party != null) {
                resource.addProperty(DCTerms.publisher, agent(model, party))
            }
        }
    }

    private fun flatParty(
        record: JsonObject,
        role: String,
    ): Party? {
        val lastName = flatValues(record, "t02_address.lastname").firstOrNull()
        val individualName =
            lastName?.let {
                listOfNotNull(
                    flatValues(record, "t02_address.title").firstOrNull(),
                    flatValues(record, "t02_address.firstname").firstOrNull(),
                    it,
                ).joinToString(" ")
            }
        val organisation =
            if (individualName != null) {
                flatValues(record, "t02_address.institution").firstOrNull()
            } else {
                flatValues(record, "t02_address.institution", "t02_address.address_value").firstOrNull()
            }
        val emails =
            (flatValues(record, "t02_address.email") +
                flatValues(record, "t021_communication.comm_value").filter { emailUri(it) != null })
                .mapNotNull(::cleanText)
                .distinct()
        if (individualName == null && organisation == null && emails.isEmpty()) return null

        return Party(
            organisation = organisation,
            individualName = individualName,
            emails = emails,
            street = flatValues(record, "t02_address.street").firstOrNull(),
            city = flatValues(record, "t02_address.city").firstOrNull(),
            postalCode = flatValues(record, "t02_address.postcode").firstOrNull(),
            country = flatValues(record, "t02_address.country").firstOrNull(),
            role = role,
        )
    }

    private fun partyFromNode(node: Node): Party? {
        val individual = cleanText(IdfXml.getString(node, "gmd:individualName/gco:CharacterString"))
        val organisation = cleanText(IdfXml.getString(node, "gmd:organisationName/gco:CharacterString"))
        val position = cleanText(IdfXml.getString(node, "gmd:positionName/gco:CharacterString"))
        if (individual == null && organisation == null && position == null) return null

        fun values(expression: String): List<String> =
            IdfXml
                .getNodeList(node, expression)
                ?.let { nodes -> (0 until nodes.length).mapNotNull { cleanText(nodes.item(it)?.textContent) } }
                .orEmpty()

        fun value(expression: String): String? = cleanText(IdfXml.getString(node, expression))

        val address = "gmd:contactInfo/gmd:CI_Contact/gmd:address/gmd:CI_Address/"
        val deliveryPoints = values("${address}gmd:deliveryPoint/gco:CharacterString")
        return Party(
            organisation = organisation,
            individualName = individual,
            position = position,
            emails = values("${address}gmd:electronicMailAddress/gco:CharacterString"),
            phones = values("gmd:contactInfo/gmd:CI_Contact/gmd:phone/gmd:CI_Telephone/gmd:voice/gco:CharacterString"),
            url =
                absoluteUrl(
                    value("gmd:contactInfo/gmd:CI_Contact/gmd:onlineResource/gmd:CI_OnlineResource/gmd:linkage/gmd:URL"),
                ),
            street = deliveryPoints.joinToString(", ").takeIf(String::isNotBlank),
            city = value("${address}gmd:city/gco:CharacterString"),
            postalCode = value("${address}gmd:postalCode/gco:CharacterString"),
            region = value("${address}gmd:administrativeArea/gco:CharacterString"),
            country = value("${address}gmd:country/gco:CharacterString"),
            role = value("gmd:role/gmd:CI_RoleCode/@codeListValue").orEmpty(),
        )
    }

    private fun contactPoint(
        model: Model,
        party: Party,
    ): Resource =
        model.createResource().apply {
            addProperty(
                RDF.type,
                model.createResource(GeoDcatVocabulary.VCARD + if (party.individualName != null) "Individual" else "Organization"),
            )
            addProperty(RDF.type, model.createResource(GeoDcatVocabulary.VCARD + "Kind"))
            (party.individualName ?: party.organisation ?: party.position)?.let {
                addProperty(model.createProperty(GeoDcatVocabulary.VCARD + "fn"), it)
            }
            party.organisation?.let {
                addProperty(model.createProperty(GeoDcatVocabulary.VCARD + "organization-name"), it)
            }
            party.position?.let {
                addProperty(model.createProperty(GeoDcatVocabulary.VCARD + "title"), it)
            }
            party.emails.mapNotNull(::emailUri).forEach { email ->
                addProperty(
                    model.createProperty(GeoDcatVocabulary.VCARD + "hasEmail"),
                    model.createResource(email),
                )
            }
            party.phones.mapNotNull(::telUri).forEach { phone ->
                addProperty(
                    model.createProperty(GeoDcatVocabulary.VCARD + "hasTelephone"),
                    model.createResource(phone),
                )
            }
            party.url?.let {
                addProperty(
                    model.createProperty(GeoDcatVocabulary.VCARD + "hasURL"),
                    model.createResource(it),
                )
            }
            val vcard = GeoDcatVocabulary.VCARD
            val addressValues =
                listOf(
                    "street-address" to party.street,
                    "locality" to party.city,
                    "postal-code" to party.postalCode,
                    "region" to party.region,
                    "country-name" to party.country,
                )
            if (addressValues.any { it.second != null }) {
                val address = model.createResource()
                address.addProperty(RDF.type, model.createResource(vcard + "Address"))
                addressValues.forEach { (property, value) ->
                    value?.let { address.addProperty(model.createProperty(vcard + property), it) }
                }
                addProperty(model.createProperty(vcard + "hasAddress"), address)
                listOf(
                    "hasStreetAddress" to party.street,
                    "hasPostalCode" to party.postalCode,
                    "hasLocality" to party.city,
                    "hasCountryName" to party.country,
                ).forEach { (property, value) ->
                    value?.let { addProperty(model.createProperty(vcard + property), it) }
                }
            }
        }

    private fun agent(
        model: Model,
        party: Party,
    ): Resource =
        model.createResource().apply {
            addProperty(RDF.type, model.createResource(GeoDcatVocabulary.FOAF + "Agent"))
            addProperty(model.createProperty(GeoDcatVocabulary.FOAF + "name"), party.name)
            party.emails.firstNotNullOfOrNull(::emailUri)?.let {
                addProperty(
                    model.createProperty(GeoDcatVocabulary.FOAF + "mbox"),
                    model.createResource(it),
                )
            }
            absoluteUrl(party.url)?.let {
                addProperty(
                    model.createProperty(GeoDcatVocabulary.FOAF + "homepage"),
                    model.createResource(it),
                )
            }
        }

    private fun addAccessRights(
        model: Model,
        resource: Resource,
        idf: org.w3c.dom.Document?,
    ) {
        val restrictions =
            stringList(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:resourceConstraints/gmd:MD_LegalConstraints/gmd:accessConstraints/gmd:MD_RestrictionCode/@codeListValue",
            )
        val noLimitations =
            restrictions.any { it.equals("otherRestrictions", true) } &&
                stringList(
                    idf,
                    "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:resourceConstraints/gmd:MD_LegalConstraints/gmd:otherConstraints/gco:CharacterString",
                ).any { it.contains("noLimitations", true) || it.contains("no limitations", true) }
        val access = if (restrictions.isEmpty() || noLimitations) "PUBLIC" else "RESTRICTED"
        resource.addProperty(
            DCTerms.accessRights,
            model.createResource("http://publications.europa.eu/resource/authority/access-right/$access"),
        )
        // resource.addProperty(RDFS.comment, "TODO: confirm access-rights mapping")
    }

    private fun addMaintenanceFrequency(
        model: Model,
        resource: Resource,
        record: JsonObject,
        idf: org.w3c.dom.Document?,
    ) {
        val frequency =
            first(
                record,
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:resourceMaintenance/gmd:MD_MaintenanceInformation/gmd:maintenanceAndUpdateFrequency/gmd:MD_MaintenanceFrequencyCode/@codeListValue",
                "maintenanceFrequency",
                "maintenance_frequency",
            ) ?: return
        val code = GeoDcatVocabulary.frequencies[frequency.lowercase().filter(Char::isLetter)] ?: return
        resource.addProperty(
            DCTerms.accrualPeriodicity,
            model.createResource(GeoDcatVocabulary.FREQUENCY_AUTHORITY + code),
        )
    }

    private fun addProvenance(
        model: Model,
        resource: Resource,
        record: JsonObject,
        idf: org.w3c.dom.Document?,
    ) {
        val statement =
            first(
                record,
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:dataQualityInfo/gmd:DQ_DataQuality/gmd:lineage/gmd:LI_Lineage/gmd:statement/gco:CharacterString",
                "lineage",
            ) ?: return
        val provenance =
            model.createResource()
                .addProperty(RDF.type, model.createResource(GeoDcatVocabulary.DCT + "ProvenanceStatement"))
                .addProperty(RDFS.label, statement)
        resource.addProperty(DCTerms.provenance, provenance)
    }

    private fun addConformity(
        model: Model,
        resource: Resource,
        idf: org.w3c.dom.Document?,
    ) {
        val conformityNodes =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:dataQualityInfo/gmd:DQ_DataQuality/gmd:report/gmd:DQ_DomainConsistency/gmd:result/gmd:DQ_ConformanceResult",
            )
        conformityNodes.forEach { node ->
            val title =
                IdfXml.getString(node, "gmd:specification/gmd:CI_Citation/gmd:title/gco:CharacterString")
                    ?: return@forEach
            val standard =
                model.createResource().addProperty(
                    RDF.type,
                    model.createResource(GeoDcatVocabulary.DCT + "Standard"),
                )
            standard.addProperty(DCTerms.title, title)
            resource.addProperty(DCTerms.conformsTo, standard)
        }
        val crsCodes =
            stringList(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:referenceSystemInfo/gmd:MD_ReferenceSystem/gmd:referenceSystemIdentifier/gmd:RS_Identifier/gmd:code/gco:CharacterString",
            )
        crsCodes.forEach { code ->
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

    private fun addSpatialResolution(
        model: Model,
        resource: Resource,
        record: JsonObject,
        idf: org.w3c.dom.Document?,
    ) {
        val distance =
            first(
                record,
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:spatialResolution/gmd:MD_Resolution/gmd:distance/gco:Distance",
                "distance",
                "spatialResolution",
            ) ?: return
        val value = distance.substringBefore(' ').toDoubleOrNull() ?: return
        resource.addProperty(
            model.createProperty(GeoDcatVocabulary.DCAT + "spatialResolutionInMeters"),
            model.createTypedLiteral(value.toString(), XSDDatatype.XSDdecimal),
        )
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

    private fun addDistributions(
        model: Model,
        resource: Resource,
        record: JsonObject,
        idf: org.w3c.dom.Document?,
        baseUrl: String,
        isService: Boolean,
    ) {
        val onlineResources =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:distributionInfo/gmd:MD_Distribution/gmd:transferOptions/gmd:MD_DigitalTransferOptions/gmd:onLine/gmd:CI_OnlineResource",
            )
        onlineResources.forEach { online ->
            val url = IdfXml.getString(online, "gmd:linkage/gmd:URL") ?: return@forEach
            val function = IdfXml.getString(online, "gmd:function/gmd:CI_OnLineFunctionCode/@codeListValue").orEmpty()
            if (function.equals("information", true) || function.equals("search", true)) {
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.FOAF + "page"),
                    model.createResource(resolveUrl(url, baseUrl)),
                )
                return@forEach
            }
            if (isService) return@forEach
            val distribution = model.createResource()
            distribution.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "Distribution"))
            val accessUrl = resolveUrl(url, baseUrl)
            distribution.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "accessURL"),
                model.createResource(accessUrl),
            )
            if (function.equals("download", true)) {
                distribution.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "downloadURL"),
                    model.createResource(accessUrl),
                )
            }
            IdfXml
                .getString(
                    online,
                    "gmd:name/gco:CharacterString",
                )?.let { distribution.addProperty(DCTerms.title, it) }
            IdfXml.getString(online, "gmd:description/gco:CharacterString")?.let {
                distribution.addProperty(DCTerms.description, it)
            }
            val profile = IdfXml.getString(online, "gmd:applicationProfile/gco:CharacterString")
            addFormat(model, distribution, profile)
            addLicense(
                model,
                distribution,
                stringList(
                    idf,
                    "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:resourceConstraints/gmd:MD_LegalConstraints/gmd:otherConstraints/gco:CharacterString",
                ),
            )
            resource.addProperty(model.createProperty(GeoDcatVocabulary.DCAT + "distribution"), distribution)
        }
        val flatUrl = first(record, idf, "", "url")?.takeIf(String::isNotBlank)
        if (!isService && onlineResources.isEmpty() && flatUrl != null) {
            val distribution =
                model.createResource().addProperty(
                    RDF.type,
                    model.createResource(GeoDcatVocabulary.DCAT + "Distribution"),
                )
            val resolved = resolveUrl(flatUrl, baseUrl)
            distribution.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "accessURL"),
                model.createResource(resolved),
            )
            distribution.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "downloadURL"),
                model.createResource(resolved),
            )
            addFormat(model, distribution, first(record, idf, "", "applicationProfile", "format"))
            resource.addProperty(model.createProperty(GeoDcatVocabulary.DCAT + "distribution"), distribution)
        }
    }

    private fun addFormat(
        model: Model,
        distribution: Resource,
        profile: String?,
    ) {
        if (profile.isNullOrBlank()) return
        val normalizedProfile = profile.trim().lowercase()
        val token = normalizedProfile.substringAfterLast('/').substringAfterLast('.')
        val code = GeoDcatVocabulary.fileTypes[normalizedProfile] ?: GeoDcatVocabulary.fileTypes[token] ?: return
        distribution.addProperty(DCTerms.format, model.createResource(GeoDcatVocabulary.FILE_TYPE_AUTHORITY + code))
    }

    private fun addLicense(
        model: Model,
        distribution: Resource,
        restrictions: List<String>,
    ) {
        val jsonText = restrictions.firstOrNull { it.trimStart().startsWith('{') || it.trimStart().startsWith('[') }
        if (jsonText != null) {
            val json = runCatching { Json.parseToJsonElement(jsonText) }.getOrNull()
            val objects =
                when (json) {
                    is JsonArray -> json.mapNotNull { it as? JsonObject }
                    is JsonObject -> listOf(json)
                    else -> emptyList()
                }
            val license = objects.firstOrNull { it["id"].asSafeString().isNotBlank() }
            val id = license?.get("id").asSafeString()
            if (id.isNotBlank()) {
                distribution.addProperty(
                    DCTerms.license,
                    model.createResource("http://dcat-ap.de/def/licenses/$id"),
                )
            }
            val attribution =
                license
                    ?.get(
                        "quelle",
                    ).asSafeString()
                    .ifBlank { license?.get("attribution").asSafeString() }
            if (attribution.isNotBlank()) {
                distribution.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCATDE + "licenseAttributionByText"),
                    attribution,
                )
            }
        }
        val attribution = restrictions.firstOrNull { it.contains("Quellenvermerk:", true) }
        val attributionText =
            attribution?.let { text ->
                val marker = "Quellenvermerk:"
                text.substring(text.indexOf(marker, ignoreCase = true) + marker.length).trim()
            }
        if (!attributionText.isNullOrBlank()) {
            distribution.addProperty(
                model.createProperty(GeoDcatVocabulary.DCATDE + "licenseAttributionByText"),
                attributionText,
            )
        }
    }

    private fun addServiceProperties(
        model: Model,
        resource: Resource,
        record: JsonObject,
        idf: org.w3c.dom.Document?,
        itemUri: String,
        baseUrl: String,
    ) {
        val endpoints =
            stringList(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/srv:SV_ServiceIdentification/srv:containsOperations/srv:SV_OperationMetadata/srv:connectPoint/gmd:CI_OnlineResource/gmd:linkage/gmd:URL",
            )
        val endpointUrls =
            endpoints.ifEmpty {
                flatValues(record, "t011_obj_serv_op_connpoint.connect_point", "capabilities_url")
            }
        endpointUrls.forEach {
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "endpointURL"),
                model.createResource(resolveUrl(it, baseUrl)),
            )
        }
        val capabilityOperation =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/srv:SV_ServiceIdentification/srv:containsOperations/srv:SV_OperationMetadata",
            ).firstOrNull { operation ->
                val operationName =
                    IdfXml.getString(operation, "srv:operationName/gco:CharacterString")
                        ?: IdfXml.getString(operation, "srv:operationName/gco:LocalName")
                        ?: IdfXml.getString(operation, "srv:operationName")
                operationName?.contains("GetCapabilities", true) == true
            }
        val operationCapabilities =
            capabilityOperation?.let {
                IdfXml.getString(it, "srv:connectPoint/gmd:CI_OnlineResource/gmd:linkage/gmd:URL")
            }
        val capabilities =
            operationCapabilities ?: onlineResources(idf)
                .firstOrNull { (url, name, desc) ->
                    url.contains("GetCapabilities", true) || name.contains("GetCapabilities", true) ||
                        desc.contains("GetCapabilities", true)
                }?.first
        capabilities?.let {
            resource.addProperty(
                model.createProperty(GeoDcatVocabulary.DCAT + "endpointDescription"),
                model.createResource(resolveUrl(it, baseUrl)),
            )
        }
        val operatesOn =
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/srv:SV_ServiceIdentification/srv:operatesOn",
            )
        operatesOn.forEach { node ->
            val uuid =
                (node as? org.w3c.dom.Element)
                    ?.getAttributeNS(
                        "http://www.w3.org/1999/xlink",
                        "uuidref",
                    ).orEmpty()
            val href = (node as? org.w3c.dom.Element)?.getAttributeNS("http://www.w3.org/1999/xlink", "href").orEmpty()
            val target =
                when {
                    uuid.isNotBlank() -> "${itemUri.substringBeforeLast("/")}/$uuid"
                    href.isNotBlank() -> href
                    else -> ""
                }
            if (target.isNotBlank()) {
                resource.addProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "servesDataset"),
                    model.createResource(target),
                )
            }
        }
        addLicense(
            model,
            resource,
            stringList(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:resourceConstraints/gmd:MD_LegalConstraints/gmd:otherConstraints/gco:CharacterString",
            ),
        )
        if (!resource.hasProperty(DCTerms.license)) {
            first(record, idf, "", "license")?.let {
                resource.addProperty(DCTerms.license, model.createResource("http://dcat-ap.de/def/licenses/$it"))
            }
        }
    }

    private fun onlineResources(idf: org.w3c.dom.Document?): List<Triple<String, String, String>> =
        nodes(
            idf,
            "idf:html/idf:body/idf:idfMdMetadata/gmd:distributionInfo/gmd:MD_Distribution/gmd:transferOptions/gmd:MD_DigitalTransferOptions/gmd:onLine/gmd:CI_OnlineResource",
        ).mapNotNull { node ->
            val url = IdfXml.getString(node, "gmd:linkage/gmd:URL") ?: return@mapNotNull null
            Triple(
                url,
                IdfXml.getString(node, "gmd:name/gco:CharacterString").orEmpty(),
                IdfXml.getString(node, "gmd:description/gco:CharacterString").orEmpty(),
            )
        }

    private fun addCatalog(
        model: Model,
        catalogUri: String,
        catalogId: String,
        itemUri: String,
        resource: Resource,
        isService: Boolean,
        language: String?,
        record: JsonObject,
        idf: org.w3c.dom.Document?,
        config: GeoDcatConfig,
    ) {
        val catalog = addCatalogResource(model, catalogUri, catalogId, record, config)
        catalog.addProperty(
            model.createProperty(GeoDcatVocabulary.DCAT + if (isService) "service" else "dataset"),
            resource,
        )
        val catalogRecord = model.createResource("$itemUri#record")
        catalogRecord.addProperty(RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "CatalogRecord"))
        catalogRecord.addProperty(model.createProperty(GeoDcatVocabulary.FOAF + "primaryTopic"), resource)
        nodes(idf, "idf:html/idf:body/idf:idfMdMetadata/gmd:contact/gmd:CI_ResponsibleParty")
            .mapNotNull(::partyFromNode)
            .forEach { party ->
                catalogRecord.addProperty(model.createProperty(GeoDcatVocabulary.DCAT + "contactPoint"), contactPoint(model, party))
            }
        val dateStamp =
            first(record, idf, "idf:html/idf:body/idf:idfMdMetadata/gmd:dateStamp/gco:Date", "dateStamp")
                ?: first(
                    record,
                    idf,
                    "idf:html/idf:body/idf:idfMdMetadata/gmd:dateStamp/gco:DateTime",
                    "dateStamp",
                    "modified",
                )
        dateStamp?.let { typedDate(it)?.let { date -> catalogRecord.addProperty(DCTerms.modified, date) } }
        first(record, null, "", "created")?.let {
            typedDate(it)?.let { date ->
                catalogRecord.addProperty(DCTerms.issued, date)
            }
        }
        language?.let { lang ->
            euLanguageCode(lang)?.let { code ->
                catalogRecord.addProperty(
                    DCTerms.language,
                    model.createResource(GeoDcatVocabulary.LANGUAGE_AUTHORITY + code),
                )
            }
        }
        catalog.addProperty(model.createProperty(GeoDcatVocabulary.DCAT + "record"), catalogRecord)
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
                ?: first(record, null, "", "t03_catalogue.cat_name")
                ?: catalogId
        catalog.addProperty(DCTerms.title, catalogTitle)
        catalog.addProperty(
            DCTerms.description,
            config.catalogDescription.takeIf(String::isNotBlank) ?: catalogTitle,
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
        }
        return catalog
    }

    private fun citationIdentifier(idf: org.w3c.dom.Document?): String? =
        first(
            JsonObject(emptyMap()),
            idf,
            "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:citation/gmd:CI_Citation/gmd:identifier/gmd:MD_Identifier/gmd:code/gco:CharacterString",
        )

    private fun first(
        record: JsonObject,
        idf: org.w3c.dom.Document?,
        xpath: String,
        vararg keys: String,
    ): String? {
        val fromXml =
            if (idf != null &&
                xpath.isNotBlank()
            ) {
                IdfXml.getString(idf, xpath)?.trim()?.takeIf(String::isNotEmpty)
            } else {
                null
            }
        return fromXml
            ?: keys.asSequence().flatMap { flatValue(record, it).asSequence() }.firstOrNull(String::isNotBlank)
    }

    private fun flatValues(
        record: JsonObject,
        vararg keys: String,
    ): List<String> = keys.flatMap { key -> flatValue(record, key) }.distinct().filter(String::isNotBlank)

    private fun flatValue(
        record: JsonObject,
        key: String,
    ): List<String> {
        val value = record.getPath(key)
        return when (value) {
            is JsonArray -> value.flatMap { element -> elementStrings(element) }
            null -> emptyList()
            else -> elementStrings(value)
        }
    }

    private fun elementStrings(element: JsonElement): List<String> =
        when (element) {
            is JsonPrimitive -> {
                listOfNotNull(element.contentOrNull?.trim()?.takeIf(String::isNotEmpty))
            }

            is JsonArray -> {
                element.flatMap(::elementStrings)
            }

            is JsonObject -> {
                listOfNotNull(
                    element["value"].asSafeString().takeIf(String::isNotBlank)
                        ?: element["name"].asSafeString().takeIf(String::isNotBlank),
                )
            }
        }

    private fun nodes(
        idf: org.w3c.dom.Document?,
        xpath: String,
    ): List<Node> {
        val nodeList = idf?.let { IdfXml.getNodeList(it, xpath) } ?: return emptyList()
        return (0 until nodeList.length).mapNotNull(nodeList::item)
    }

    private fun anchorHref(node: Node): String? {
        val anchors =
            (node as? org.w3c.dom.Element)?.getElementsByTagNameNS("http://www.isotc211.org/2005/gmx", "Anchor")
                ?: return null
        return (0 until anchors.length)
            .mapNotNull { anchors.item(it) as? org.w3c.dom.Element }
            .firstNotNullOfOrNull {
                it
                    .getAttributeNS(
                        "http://www.w3.org/1999/xlink",
                        "href",
                    ).takeIf(String::isNotBlank)
            }
    }

    private fun stringList(
        idf: org.w3c.dom.Document?,
        xpath: String,
    ): List<String> = idf?.let { IdfXml.getStringList(it, xpath) }.orEmpty()

    private fun typedDate(value: String): Literal? {
        val normalized =
            value.trim().replace(Regex("([+-]\\d{2})(\\d{2})$")) {
                "${it.groupValues[1]}:${it.groupValues[2]}"
            }
        if (normalized.isEmpty()) return null
        val yearPattern = Regex("^(\\d{4})(Z|[+-]\\d{2}:\\d{2})?$")
        val yearMonthPattern = Regex("^(\\d{4}-\\d{2})(Z|[+-]\\d{2}:\\d{2})?$")
        val datePattern = Regex("^(\\d{4}-\\d{2}-\\d{2})(Z|[+-]\\d{2}:\\d{2})?$")
        val datatype = runCatching {
            when {
                yearPattern.matches(normalized) -> {
                    val match = yearPattern.matchEntire(normalized)!!
                    Year.parse(match.groupValues[1])
                    match.groupValues[2].takeIf(String::isNotEmpty)?.let(ZoneOffset::of)
                    XSDDatatype.XSDgYear
                }

                yearMonthPattern.matches(normalized) -> {
                    val match = yearMonthPattern.matchEntire(normalized)!!
                    YearMonth.parse(match.groupValues[1])
                    match.groupValues[2].takeIf(String::isNotEmpty)?.let(ZoneOffset::of)
                    XSDDatatype.XSDgYearMonth
                }

                datePattern.matches(normalized) -> {
                    val match = datePattern.matchEntire(normalized)!!
                    LocalDate.parse(match.groupValues[1])
                    match.groupValues[2].takeIf(String::isNotEmpty)?.let(ZoneOffset::of)
                    XSDDatatype.XSDdate
                }

                'T' in normalized -> {
                    val validDateTime =
                        runCatching { OffsetDateTime.parse(normalized, DateTimeFormatter.ISO_OFFSET_DATE_TIME) }.isSuccess ||
                            runCatching { LocalDateTime.parse(normalized, DateTimeFormatter.ISO_LOCAL_DATE_TIME) }.isSuccess
                    XSDDatatype.XSDdateTime.takeIf { validDateTime }
                }

                else -> null
            }
        }.getOrNull() ?: return null
        return ResourceFactory.createTypedLiteral(normalized, datatype)
    }

    private fun euLanguageCode(value: String): String? {
        val language = value.trim().substringBefore('-').substringBefore('_').lowercase()
        if (language.length == 2) {
            return runCatching { Locale.forLanguageTag(language).isO3Language.uppercase() }.getOrNull()
        }
        return GeoDcatVocabulary.languages[language] ?: language.takeIf { it.length == 3 }?.uppercase()
    }

    private fun languageTag(value: String): String? {
        val euLanguageCode = euLanguageCode(value) ?: return null
        return Locale.getISOLanguages().firstOrNull { language ->
            runCatching { Locale.forLanguageTag(language).isO3Language.equals(euLanguageCode, true) }.getOrDefault(false)
        }
    }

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

    private fun isOpenDataKeyword(
        idf: org.w3c.dom.Document?,
        value: String,
    ): Boolean =
        value.startsWith("http://", true) || value.startsWith("https://", true) ||
            nodes(
                idf,
                "idf:html/idf:body/idf:idfMdMetadata/gmd:identificationInfo/*/gmd:descriptiveKeywords/gmd:MD_Keywords/gmd:thesaurusName/gmd:CI_Citation/gmd:title/gco:CharacterString",
            ).any { it.textContent.contains("open data", true) || it.textContent.contains("data theme", true) }

    private fun resolveUrl(
        value: String,
        baseUrl: String,
    ): String {
        val trimmed = value.trim()
        if (trimmed.startsWith("//")) return "http:$trimmed"
        if (trimmed.startsWith("/") && baseUrl.isNotBlank()) return baseUrl.trimEnd('/') + trimmed
        return if (trimmed.contains("://")) trimmed else "http://$trimmed"
    }

    private fun cleanText(value: String?): String? = value?.trim()?.replace(Regex("\\s+"), " ")?.takeIf(String::isNotEmpty)

    private fun emailUri(value: String): String? {
        val email = cleanText(value)?.takeIf { '@' in it && !it.any(Char::isWhitespace) } ?: return null
        return runCatching { URI("mailto:$email") }.getOrNull()?.takeIf(URI::isAbsolute)?.toString()
    }

    private fun telUri(value: String): String? {
        val phone = cleanText(value)?.replace(Regex("[\\s().-]"), "") ?: return null
        if (!phone.matches(Regex("\\+?\\d+"))) return null
        return runCatching { URI("tel:$phone") }.getOrNull()?.takeIf(URI::isAbsolute)?.toString()
    }

    private fun absoluteUrl(value: String?): String? {
        val url = cleanText(value) ?: return null
        return runCatching { URI(url) }.getOrNull()?.takeIf(URI::isAbsolute)?.toString()
    }
}
