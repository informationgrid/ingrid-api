package de.ingrid.ingridapi.ogc.records.items

import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.apache.jena.vocabulary.DCTerms
import org.apache.jena.vocabulary.RDF
import org.apache.jena.vocabulary.RDFS
import java.io.StringWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeoDcatMapperTest {
    private val baseUrl = "http://localhost"

    @Test
    fun `extracts stored RDF from string and array fields`() {
        val storedRdf = "<rdf:RDF/>"

        assertEquals(
            storedRdf,
            GeoDcatMapper.storedRdf(Json.parseToJsonElement("""{"rdf":${JsonPrimitive(storedRdf)}}""").jsonObject),
        )
        assertEquals(
            storedRdf,
            GeoDcatMapper.storedRdf(
                Json.parseToJsonElement("""{"rdf":[null, 1, " ", ${JsonPrimitive(storedRdf)}]}""").jsonObject,
            ),
        )
        val declaredRdf = "<?xml version='1.0' encoding='UTF-8'?>\n$storedRdf"
        assertEquals(
            declaredRdf,
            GeoDcatMapper.storedRdf(
                Json.parseToJsonElement("""{"rdf":${JsonPrimitive("\n \uFEFF$declaredRdf")}}""").jsonObject,
            ),
        )
        assertEquals(
            declaredRdf,
            GeoDcatMapper.storedRdf(
                Json.parseToJsonElement("""{"rdf":[" \n", ${JsonPrimitive("  $declaredRdf")}] }""").jsonObject,
            ),
        )
        assertNull(GeoDcatMapper.storedRdf(Json.parseToJsonElement("{} ").jsonObject))
        assertNull(GeoDcatMapper.storedRdf(Json.parseToJsonElement("""{"rdf":"  "}""").jsonObject))
        assertNull(GeoDcatMapper.storedRdf(Json.parseToJsonElement("""{"rdf":"\uFEFF  "}""").jsonObject))
        assertNull(GeoDcatMapper.storedRdf(Json.parseToJsonElement("""{"rdf":7}""").jsonObject))
    }

    @Test
    fun `parses valid stored RDF and rejects malformed RDF`() {
        assertNotNull(GeoDcatMapper.parseStoredRdf(storedDatasetAndServiceRdf(), "$baseUrl/item/1"))
        val declaredRdf = "\n  <?xml version='1.0' encoding='UTF-8'?>\n${storedDatasetAndServiceRdf()}"
        val parsedDeclaredRdf = assertNotNull(GeoDcatMapper.parseStoredRdf(declaredRdf, "$baseUrl/item/1"))
        assertEquals(
            "Stored dataset",
            parsedDeclaredRdf.getResource("https://data.example.org/dataset/1").getProperty(DCTerms.title).string,
        )
        assertNull(GeoDcatMapper.parseStoredRdf("<rdf:RDF>", "$baseUrl/item/1"))
    }

    @Test
    fun `merges stored dataset and service subjects into the catalog`() {
        val stored = assertNotNull(GeoDcatMapper.parseStoredRdf(storedDatasetAndServiceRdf(), "$baseUrl/item/1"))
        val model = GeoDcatMapper.emptyModel()
        val record = Json.parseToJsonElement("""{"t03_catalogue.cat_name":"Stored catalog"}""").jsonObject
        val config =
            GeoDcatConfig(
                contributorId = "",
                catalogTitle = "Configured catalog",
                catalogDescription = "Configured description",
                catalogPublisherName = "Configured publisher",
                catalogPublisherUrl = "https://publisher.example.org",
            )

        GeoDcatMapper.mergeStoredRdf(model, stored, "test-collection", baseUrl, record, config)

        val catalog = model.getResource("$baseUrl/ogc/records/collections/test-collection")
        val dataset = model.getResource("https://data.example.org/dataset/1")
        val service = model.getResource("https://data.example.org/service/1")
        assertEquals("Configured catalog", catalog.getProperty(DCTerms.title).string)
        assertEquals("Stored dataset", dataset.getProperty(DCTerms.title).string)
        assertEquals("Stored service", service.getProperty(DCTerms.title).string)
        assertTrue(model.contains(catalog, model.createProperty(GeoDcatVocabulary.DCAT + "dataset"), dataset))
        assertTrue(model.contains(catalog, model.createProperty(GeoDcatVocabulary.DCAT + "service"), service))
        assertTrue(
            !model.containsResource(model.getResource("$baseUrl/ogc/records/collections/test-collection/items/1")),
        )
        assertEquals(GeoDcatVocabulary.DCT, model.nsPrefixMap["dct"])
    }

    @Test
    fun `adds hydra paging metadata and links for a middle page`() {
        val model = GeoDcatMapper.emptyModel()
        val itemsUrl = "$baseUrl/ogc/records/collections/test-collection/items"
        val bbox = "1,2,3,4"
        GeoDcatMapper.addPagedCollection(model, itemsUrl, 25, 10, 10, bbox)

        val currentPageUrl = buildPagingHref(itemsUrl, 10, 10, "geodcat", bbox)
        val currentPage = model.getResource(currentPageUrl)

        fun property(name: String) = model.createProperty(GeoDcatVocabulary.HYDRA + name)

        assertTrue(
            model.contains(
                currentPage,
                RDF.type,
                model.createResource(GeoDcatVocabulary.HYDRA + "PagedCollection"),
            ),
        )
        assertEquals("25", currentPage.getProperty(property("totalItems")).literal.string)
        assertEquals(
            GeoDcatVocabulary.XSD + "integer",
            currentPage.getProperty(property("totalItems")).literal.datatypeURI,
        )
        assertEquals("10", currentPage.getProperty(property("itemsPerPage")).literal.string)
        assertEquals("10", URLBuilder().takeFrom(currentPage.uri).parameters["offset"])
        assertEquals(bbox, URLBuilder().takeFrom(currentPage.uri).parameters["bbox"])
        assertEquals(
            buildPagingHref(itemsUrl, 10, 0, "geodcat", bbox),
            currentPage.getProperty(property("firstPage")).resource.uri,
        )
        assertEquals(
            buildPagingHref(itemsUrl, 10, 0, "geodcat", bbox),
            currentPage.getProperty(property("previousPage")).resource.uri,
        )
        assertEquals(
            buildPagingHref(itemsUrl, 10, 20, "geodcat", bbox),
            currentPage.getProperty(property("nextPage")).resource.uri,
        )
        assertEquals(
            buildPagingHref(itemsUrl, 10, 20, "geodcat", bbox),
            currentPage.getProperty(property("lastPage")).resource.uri,
        )
    }

    @Test
    fun `omits unavailable hydra page links and handles nonpositive limits`() {
        val itemsUrl = "$baseUrl/ogc/records/collections/test-collection/items"
        val hydra = GeoDcatVocabulary.HYDRA
        val firstPageModel = GeoDcatMapper.emptyModel()
        GeoDcatMapper.addPagedCollection(firstPageModel, itemsUrl, 25, 10, 0, null)
        val firstPage = firstPageModel.getResource(buildPagingHref(itemsUrl, 10, 0, "geodcat", null))
        assertTrue(!firstPage.hasProperty(firstPageModel.createProperty(hydra + "previousPage")))

        val lastPageModel = GeoDcatMapper.emptyModel()
        GeoDcatMapper.addPagedCollection(lastPageModel, itemsUrl, 25, 10, 20, null)
        val lastPage = lastPageModel.getResource(buildPagingHref(itemsUrl, 10, 20, "geodcat", null))
        assertTrue(!lastPage.hasProperty(lastPageModel.createProperty(hydra + "nextPage")))

        val noLimitModel = GeoDcatMapper.emptyModel()
        GeoDcatMapper.addPagedCollection(noLimitModel, itemsUrl, 25, 0, 0, null)
        val noLimitPage = noLimitModel.getResource(buildPagingHref(itemsUrl, 0, 0, "geodcat", null))
        assertEquals("25", noLimitPage.getProperty(noLimitModel.createProperty(hydra + "totalItems")).literal.string)
        assertTrue(!noLimitPage.hasProperty(noLimitModel.createProperty(hydra + "firstPage")))
        assertTrue(!noLimitPage.hasProperty(noLimitModel.createProperty(hydra + "lastPage")))
    }

    @Test
    fun `maps dataset metadata to GeoDCAT`() {
        val record =
            Json
                .parseToJsonElement(
                    """{"idf":${datasetIdf().quoteForJson()},"t03_catalogue.cat_name":"Test catalog"}""",
                ).jsonObject
        val config =
            GeoDcatConfig(
                contributorId = "http://dcat-ap.de/def/contributors/TEST",
                catalogTitle = "Configured catalog",
                catalogDescription = "Configured description",
                catalogPublisherName = "Configured publisher",
                catalogPublisherUrl = "https://publisher.example.org",
            )
        val model = GeoDcatMapper.map(record, "test-collection", "dataset-1", baseUrl, config)
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/dataset-1")
        val catalog = model.getResource("$baseUrl/ogc/records/collections/test-collection")

        fun property(uri: String) = model.createProperty(uri)

        assertEquals(GeoDcatVocabulary.GEODCATAP, model.nsPrefixMap["geodcatap"])
        assertTrue(model.contains(dataset, RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "Dataset")))
        assertTrue(model.contains(dataset, RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "Resource")))
        assertEquals("de", dataset.getProperty(DCTerms.title).literal.language)
        assertEquals(
            "http://dcat-ap.de/def/contributors/TEST",
            dataset.getProperty(property(GeoDcatVocabulary.DCATDE + "contributorID")).resource.uri,
        )
        assertEquals("Configured catalog", catalog.getProperty(DCTerms.title).string)
        assertEquals("Configured description", catalog.getProperty(DCTerms.description).string)
        val catalogPublisher = catalog.getProperty(DCTerms.publisher).resource
        assertEquals(
            "Configured publisher",
            catalogPublisher.getProperty(property(GeoDcatVocabulary.FOAF + "name")).string,
        )
        assertEquals(
            "https://publisher.example.org",
            catalogPublisher.getProperty(property(GeoDcatVocabulary.FOAF + "homepage")).resource.uri,
        )
        assertEquals("Dataset title", dataset.getProperty(DCTerms.title).string)
        assertEquals("de", dataset.getProperty(DCTerms.title).literal.language)
        assertEquals(GeoDcatVocabulary.LANGUAGE_AUTHORITY + "DEU", dataset.getProperty(DCTerms.language).resource.uri)
        assertEquals(
            "citation-id-1",
            dataset
                .getProperty(property(GeoDcatVocabulary.ADMS + "identifier"))
                .resource
                .getProperty(
                    property(GeoDcatVocabulary.SKOS + "notation"),
                ).string,
        )
        assertEquals("2024-01-15", dataset.getProperty(DCTerms.issued).literal.string)
        assertEquals(GeoDcatVocabulary.XSD + "date", dataset.getProperty(DCTerms.modified).literal.datatypeURI)

        val publisher = dataset.getProperty(DCTerms.publisher).resource
        assertEquals("Publishing Agency", publisher.getProperty(property(GeoDcatVocabulary.FOAF + "name")).string)
        val contact = dataset.getProperty(property(GeoDcatVocabulary.DCAT + "contactPoint")).resource
        val vcard = GeoDcatVocabulary.VCARD
        assertTrue(model.contains(contact, RDF.type, model.createResource(vcard + "Individual")))
        assertTrue(model.contains(contact, RDF.type, model.createResource(vcard + "Kind")))
        assertTrue(
            model.contains(
                contact,
                property(vcard + "hasEmail"),
                model.createResource("mailto:contact@example.org"),
            ),
        )
        assertEquals("Maya Contact", contact.getProperty(property(vcard + "fn")).string)
        assertEquals("Contact Agency", contact.getProperty(property(vcard + "organization-name")).string)
        assertEquals("Data Manager", contact.getProperty(property(vcard + "title")).string)
        assertEquals(
            setOf("mailto:contact@example.org", "mailto:second@example.org"),
            model.listObjectsOfProperty(contact, property(vcard + "hasEmail")).toList().map { it.asResource().uri }.toSet(),
        )
        assertEquals(
            setOf("tel:+4930123456"),
            model.listObjectsOfProperty(contact, property(vcard + "hasTelephone")).toList().map { it.asResource().uri }.toSet(),
        )
        assertEquals("https://contact.example.org", contact.getProperty(property(vcard + "hasURL")).resource.uri)
        val postalAddress = contact.getProperty(property(vcard + "hasAddress")).resource
        assertTrue(model.contains(postalAddress, RDF.type, model.createResource(vcard + "Address")))
        assertEquals("Example Street 1", postalAddress.getProperty(property(vcard + "street-address")).string)
        assertEquals("Berlin", postalAddress.getProperty(property(vcard + "locality")).string)
        assertEquals("10115", postalAddress.getProperty(property(vcard + "postal-code")).string)
        assertEquals("Berlin", postalAddress.getProperty(property(vcard + "region")).string)
        assertEquals("Germany", postalAddress.getProperty(property(vcard + "country-name")).string)
        assertEquals("Example Street 1", contact.getProperty(property(vcard + "hasStreetAddress")).string)
        assertEquals("10115", contact.getProperty(property(vcard + "hasPostalCode")).string)
        assertEquals("Berlin", contact.getProperty(property(vcard + "hasLocality")).string)
        assertEquals("Germany", contact.getProperty(property(vcard + "hasCountryName")).string)

        val catalogRecord = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/dataset-1#record")
        val metadataContact = catalogRecord.getProperty(property(GeoDcatVocabulary.DCAT + "contactPoint")).resource
        assertEquals("Metadata Contact", metadataContact.getProperty(property(vcard + "fn")).string)
        assertEquals("Metadata Office", metadataContact.getProperty(property(vcard + "organization-name")).string)
        assertEquals("mailto:metadata@example.org", metadataContact.getProperty(property(vcard + "hasEmail")).resource.uri)
        model.write(StringWriter(), "TURTLE")
        assertEquals(
            "http://dcat-ap.de/def/licenses/cc-by",
            dataset
                .getProperty(
                    property(GeoDcatVocabulary.DCAT + "distribution"),
                ).resource
                .getProperty(DCTerms.license)
                .resource.uri,
        )

        val distribution = dataset.getProperty(property(GeoDcatVocabulary.DCAT + "distribution")).resource
        assertEquals(
            "http://localhost/documents/dataset.csv",
            distribution
                .getProperty(
                    property(GeoDcatVocabulary.DCAT + "downloadURL"),
                ).resource.uri,
        )
        assertEquals(
            GeoDcatVocabulary.FILE_TYPE_AUTHORITY + "CSV",
            distribution.getProperty(DCTerms.format).resource.uri,
        )
        val provenance = dataset.getProperty(DCTerms.provenance).resource
        assertTrue(model.contains(provenance, RDF.type, model.createResource(GeoDcatVocabulary.DCT + "ProvenanceStatement")))
        assertEquals("Derived from annual monitoring.", provenance.getProperty(RDFS.label).string)
        val temporal = dataset.getProperty(DCTerms.temporal).resource
        assertTrue(model.contains(temporal, RDF.type, model.createResource(GeoDcatVocabulary.DCT + "PeriodOfTime")))
        assertEquals("2020-01-01", temporal.getProperty(property(GeoDcatVocabulary.DCAT + "startDate")).literal.string)
        assertEquals(
            "2023-12-31",
            temporal.getProperty(property(GeoDcatVocabulary.DCAT + "endDate")).literal.string,
        )
        assertTrue(
            dataset
                .getProperty(
                    DCTerms.spatial,
                ).resource
                .getProperty(property(GeoDcatVocabulary.DCAT + "bbox"))
                .literal.string
                .contains("6.0 50.0"),
        )
        assertTrue(model.contains(dataset, property(GeoDcatVocabulary.DCAT + "keyword"), "Water quality"))
        assertTrue(
            model.contains(
                dataset,
                property(GeoDcatVocabulary.DCAT + "theme"),
                model.createResource(GeoDcatVocabulary.DATA_THEME_AUTHORITY + "ENVI"),
            ),
        )
        assertEquals(
            GeoDcatVocabulary.FREQUENCY_AUTHORITY + "ANNUAL",
            dataset.getProperty(DCTerms.accrualPeriodicity).resource.uri,
        )
        assertEquals(GeoDcatVocabulary.LANGUAGE_AUTHORITY + "DEU", dataset.getProperty(DCTerms.language).resource.uri)
        assertTrue(dataset.hasProperty(property(GeoDcatVocabulary.DCATAP + "hvdCategory")))
        assertEquals(
            GeoDcatVocabulary.HVD_LEGISLATION,
            dataset
                .getProperty(
                    property(GeoDcatVocabulary.DCATAP + "applicableLegislation"),
                ).resource.uri,
        )
        assertTrue(
            dataset.listProperties(DCTerms.conformsTo).toList().any {
                it.resource.getProperty(DCTerms.title)?.string ==
                    "INSPIRE data specification"
            },
        )
        assertEquals("2024-02-25", catalogRecord.getProperty(DCTerms.modified).literal.string)
    }

    @Test
    fun `maps ISO topic categories to DCAT themes`() {
        val idf =
            datasetIdf()
                .replace(
                    "<gmd:MD_DataIdentification>",
                    """<gmd:MD_DataIdentification>
          <gmd:topicCategory><gmd:MD_TopicCategoryCode>farming</gmd:MD_TopicCategoryCode></gmd:topicCategory>
          <gmd:topicCategory><gmd:MD_TopicCategoryCode>economy</gmd:MD_TopicCategoryCode></gmd:topicCategory>
          <gmd:topicCategory><gmd:MD_TopicCategoryCode>planningCadastre</gmd:MD_TopicCategoryCode></gmd:topicCategory>""",
                ).replace(
                    "<gmd:MD_Keywords>",
                    "<gmd:MD_Keywords><gmd:keyword><gco:CharacterString>Energiequellen</gco:CharacterString></gmd:keyword>",
                )
        val record = Json.parseToJsonElement("""{"idf":${idf.quoteForJson()}}""").jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "theme-1", baseUrl)
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/theme-1")
        val themeProperty = model.createProperty(GeoDcatVocabulary.DCAT + "theme")
        val themes =
            dataset
                .listProperties(themeProperty)
                .toList()
                .map { it.resource.uri.substringAfterLast('/') }
                .toSet()

        assertEquals(setOf("AGRI", "ENVI", "ECON", "ENER", "TECH", "REGI", "GOVE"), themes)
        assertTrue(
            model.contains(dataset, model.createProperty(GeoDcatVocabulary.DCAT + "keyword"), "Energiequellen"),
        )
    }

    @Test
    fun `maps flat contact details when IDF contact is unavailable`() {
        val record =
            Json
                .parseToJsonElement(
                    """{"t02_address.institution":"Flat Institution","t02_address.lastname":"  ","t02_address.email":" flat@example.org ","t02_address.street":"Main Street 2","t02_address.postcode":"10117","t02_address.city":"Berlin","t02_address.country":"Germany","t021_communication.comm_value":["not-an-email","communication@example.org"]}""",
                ).jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "flat-contact", baseUrl)
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/flat-contact")
        val contact = dataset.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "contactPoint")).resource
        val vcard = GeoDcatVocabulary.VCARD

        assertTrue(model.contains(contact, RDF.type, model.createResource(vcard + "Organization")))
        assertTrue(model.contains(contact, RDF.type, model.createResource(vcard + "Kind")))
        assertEquals("Flat Institution", contact.getProperty(model.createProperty(vcard + "fn")).string)
        assertEquals(
            setOf("mailto:flat@example.org", "mailto:communication@example.org"),
            model
                .listObjectsOfProperty(contact, model.createProperty(vcard + "hasEmail"))
                .toList()
                .map { it.asResource().uri }
                .toSet(),
        )
        assertEquals("Main Street 2", contact.getProperty(model.createProperty(vcard + "hasStreetAddress")).string)
        assertEquals("10117", contact.getProperty(model.createProperty(vcard + "hasPostalCode")).string)
        assertEquals("Berlin", contact.getProperty(model.createProperty(vcard + "hasLocality")).string)
        assertEquals("Germany", contact.getProperty(model.createProperty(vcard + "hasCountryName")).string)
    }

    @Test
    fun `maps flat address with last name as an individual`() {
        val record =
            Json
                .parseToJsonElement(
                    """{"t02_address.title":"Dr.","t02_address.firstname":"Max","t02_address.lastname":"Mustermann","t02_address.institution":"Flat Institution"}""",
                ).jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "flat-individual", baseUrl)
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/flat-individual")
        val contact = dataset.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "contactPoint")).resource
        val vcard = GeoDcatVocabulary.VCARD

        assertTrue(model.contains(contact, RDF.type, model.createResource(vcard + "Individual")))
        assertEquals("Dr. Max Mustermann", contact.getProperty(model.createProperty(vcard + "fn")).string)
        assertEquals("Flat Institution", contact.getProperty(model.createProperty(vcard + "organization-name")).string)
    }

    @Test
    fun `maps flat address with last name and no institution as an individual`() {
        val record =
            Json
                .parseToJsonElement(
                    """{"t02_address.firstname":"Max","t02_address.lastname":"Mustermann","t02_address.address_value":"Personal address"}""",
                ).jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "flat-individual-no-organisation", baseUrl)
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/flat-individual-no-organisation")
        val contact = dataset.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "contactPoint")).resource
        val vcard = GeoDcatVocabulary.VCARD

        assertTrue(model.contains(contact, RDF.type, model.createResource(vcard + "Individual")))
        assertEquals("Max Mustermann", contact.getProperty(model.createProperty(vcard + "fn")).string)
        assertFalse(contact.hasProperty(model.createProperty(vcard + "organization-name")))
    }

    @Test
    fun `omits relative contact URLs`() {
        val record =
            Json
                .parseToJsonElement(
                    """{"idf":${datasetIdf().replace("https://contact.example.org", "/contact").quoteForJson()}}""",
                ).jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "relative-contact", baseUrl)
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/relative-contact")
        val contact = dataset.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "contactPoint")).resource

        assertFalse(contact.hasProperty(model.createProperty(GeoDcatVocabulary.VCARD + "hasURL")))
        model.write(StringWriter(), "TURTLE")
    }

    @Test
    fun `uses GeoDCAT namespace for party roles`() {
        val idf = datasetIdf().replace("codeListValue=\"publisher\"", "codeListValue=\"custodian\"")
        val record = Json.parseToJsonElement("""{"idf":${idf.quoteForJson()}}""").jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "custodian-1", baseUrl)
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/custodian-1")
        val custodian = dataset.getProperty(model.createProperty(GeoDcatVocabulary.GEODCATAP + "custodian")).resource

        assertEquals("http://data.europa.eu/930/", model.nsPrefixMap["geodcatap"])
        assertEquals("Publishing Agency", custodian.getProperty(model.createProperty(GeoDcatVocabulary.FOAF + "name")).string)
    }

    @Test
    fun `maps regional keys to political geocoding properties`() {
        val record = Json.parseToJsonElement("""{"regionKey":"03"}""").jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "region-1", baseUrl)
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/region-1")
        val politicalGeocodingUri = model.createProperty(GeoDcatVocabulary.DCATDE + "politicalGeocodingURI")
        val levelUri = model.createProperty(GeoDcatVocabulary.DCATDE + "politicalGeocodingLevelURI")

        assertEquals("http://dcat-ap.de/def/politicalGeocoding/regionalKey/03", dataset.getProperty(politicalGeocodingUri).resource.uri)
        assertEquals("http://dcat-ap.de/def/politicalGeocoding/Level/state", dataset.getProperty(levelUri).resource.uri)
        assertTrue(!dataset.hasProperty(DCTerms.spatial, model.createResource("http://dcat-ap.de/def/politicalGeocoding/regionalKey/03")))
    }

    @Test
    fun `maps MIME types to EU file type codes`() {
        val profiles = mapOf("application/geopackage+sqlite3" to "GPKG", "text/csv" to "CSV")

        profiles.forEach { (profile, code) ->
            val record = Json.parseToJsonElement("""{"url":"/download","format":"$profile"}""").jsonObject
            val model = GeoDcatMapper.map(record, "test-collection", "format-${code.lowercase()}", baseUrl)
            val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/format-${code.lowercase()}")
            val distribution = dataset.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "distribution")).resource

            assertEquals(GeoDcatVocabulary.FILE_TYPE_AUTHORITY + code, distribution.getProperty(DCTerms.format).resource.uri)
        }
    }

    @Test
    fun `maps two letter language codes consistently`() {
        val record = Json.parseToJsonElement("""{"idf":"<invalid","title":"German title","lang":"de"}""").jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "language-1", baseUrl)
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/language-1")
        val catalogRecord = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/language-1#record")

        assertEquals("de", dataset.getProperty(DCTerms.title).literal.language)
        assertEquals(GeoDcatVocabulary.LANGUAGE_AUTHORITY + "DEU", dataset.getProperty(DCTerms.language).resource.uri)
        assertEquals(GeoDcatVocabulary.LANGUAGE_AUTHORITY + "DEU", catalogRecord.getProperty(DCTerms.language).resource.uri)
    }

    @Test
    fun `maps service endpoints and operated dataset`() {
        val record = Json.parseToJsonElement("""{"idf":${serviceIdf().quoteForJson()}}""").jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "service-1", baseUrl)
        val service = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/service-1")

        assertTrue(model.contains(service, RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "DataService")))
        assertTrue(model.contains(service, RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "Resource")))
        assertTrue(!service.hasProperty(model.createProperty(GeoDcatVocabulary.DCATDE + "contributorID")))
        assertEquals(
            "https://maps.example.org/wms",
            service
                .getProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "endpointURL"),
                ).resource.uri,
        )
        assertEquals(
            "https://maps.example.org/wms",
            service
                .getProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "endpointDescription"),
                ).resource.uri,
        )
        assertEquals(
            "$baseUrl/ogc/records/collections/test-collection/items/dataset-1",
            service.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "servesDataset")).resource.uri,
        )
    }

    @Test
    fun `maps a time instant to matching period start and end dates`() {
        val idf = replaceTimePeriod(datasetIdf(), "<gml:TimeInstant><gml:timePosition>2021-05-06</gml:timePosition></gml:TimeInstant>")
        val model = mapDatasetIdf(idf, "instant-1")
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/instant-1")
        val temporal = dataset.getProperty(DCTerms.temporal).resource

        assertEquals(1, model.listObjectsOfProperty(dataset, DCTerms.temporal).toList().size)
        assertEquals("2021-05-06", temporal.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "startDate")).literal.string)
        assertEquals("2021-05-06", temporal.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "endDate")).literal.string)
    }

    @Test
    fun `maps nested begin and end instants as one period`() {
        val idf =
            replaceTimePeriod(
                datasetIdf(),
                "<gml:TimePeriod><gml:begin><gml:TimeInstant><gml:timePosition>2020-02-03</gml:timePosition></gml:TimeInstant></gml:begin><gml:end><gml:TimeInstant><gml:timePosition>2023-04-05</gml:timePosition></gml:TimeInstant></gml:end></gml:TimePeriod>",
            )
        val model = mapDatasetIdf(idf, "nested-time-1")
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/nested-time-1")
        val temporal = dataset.getProperty(DCTerms.temporal).resource

        assertEquals(1, model.listObjectsOfProperty(dataset, DCTerms.temporal).toList().size)
        assertEquals("2020-02-03", temporal.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "startDate")).literal.string)
        assertEquals("2023-04-05", temporal.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "endDate")).literal.string)
    }

    @Test
    fun `maps year-only temporal positions as gYear`() {
        val idf = replaceTimePeriod(datasetIdf(), "<gml:TimePeriod><gml:beginPosition>2020</gml:beginPosition></gml:TimePeriod>")
        val model = mapDatasetIdf(idf, "year-only-1")
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/year-only-1")
        val startDate = dataset.getProperty(DCTerms.temporal).resource
            .getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "startDate")).literal

        assertEquals("2020", startDate.string)
        assertEquals(GeoDcatVocabulary.XSD + "gYear", startDate.datatypeURI)
    }

    @Test
    fun `supports year month and timezone date lexical forms`() {
        val cases =
            listOf(
                Triple("2020-06", "2020-06", "gYearMonth"),
                Triple("2020-01-01Z", "2020-01-01Z", "date"),
                Triple("2020-01-01+01:00", "2020-01-01+01:00", "date"),
                Triple("2020-01-01T00:00:00+0100", "2020-01-01T00:00:00+01:00", "dateTime"),
            )

        cases.forEachIndexed { index, [input, expected, datatype] ->
            val idf =
                replaceTimePeriod(
                    datasetIdf(),
                    "<gml:TimePeriod><gml:beginPosition>$input</gml:beginPosition></gml:TimePeriod>",
                )
            val model = mapDatasetIdf(idf, "date-form-$index")
            val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/date-form-$index")
            val startDate = dataset.getProperty(DCTerms.temporal).resource
                .getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "startDate")).literal

            assertEquals(expected, startDate.string)
            assertEquals(GeoDcatVocabulary.XSD + datatype, startDate.datatypeURI)
        }
    }

    @Test
    fun `does not create periods for unparseable dates`() {
        val idf = replaceTimePeriod(datasetIdf(), "<gml:TimePeriod><gml:beginPosition>not-a-date</gml:beginPosition></gml:TimePeriod>")
        val model = mapDatasetIdf(idf, "invalid-date-1")
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/invalid-date-1")

        assertNull(dataset.getProperty(DCTerms.temporal))
    }

    @Test
    fun `ignores temporal extents outside identification info`() {
        val idf =
            datasetIdf()
                .replace(
                    Regex("<gmd:temporalElement>.*?</gmd:temporalElement>", setOf(RegexOption.DOT_MATCHES_ALL)),
                    "",
                ).replace(
                    "<gmd:DQ_DataQuality>",
                    """<gmd:DQ_DataQuality><gmd:scope><gmd:DQ_Scope><gmd:extent><gmd:EX_Extent><gmd:temporalElement><gmd:EX_TemporalExtent><gmd:extent><gml:TimePeriod><gml:beginPosition>2020-01-01</gml:beginPosition><gml:endPosition>2023-12-31</gml:endPosition></gml:TimePeriod></gmd:extent></gmd:EX_TemporalExtent></gmd:temporalElement></gmd:EX_Extent></gmd:extent></gmd:DQ_Scope></gmd:scope>""",
                )
        val model = mapDatasetIdf(idf, "quality-time-1")
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/quality-time-1")

        assertNull(dataset.getProperty(DCTerms.temporal))
    }

    @Test
    fun `uses flat fields when IDF XML is malformed or missing`() {
        val record =
            Json
                .parseToJsonElement(
                    """{"idf":"<invalid","title":"Flat title","modified":"2024-05-06","obj_class":"3","t011_obj_serv_op_connpoint.connect_point":"service.example.org/wms","url":"/documents/flat.zip","format":"zip"}""",
                ).jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "flat-1", baseUrl)
        val service = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/flat-1")

        assertEquals("Flat title", service.getProperty(DCTerms.title).string)
        assertEquals("2024-05-06", service.getProperty(DCTerms.modified).literal.string)
        assertTrue(model.contains(service, RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "DataService")))
        assertEquals(
            "http://service.example.org/wms",
            service
                .getProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "endpointURL"),
                ).resource.uri,
        )
        assertNull(service.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "distribution")))
    }

    @Test
    fun `uses nested fields including fields in arrays when IDF XML is malformed`() {
        val record =
            Json
                .parseToJsonElement(
                    """{"idf":"<invalid","title":"Nested title","t01_object":{"obj_class":"3"},"t03_catalogue":{"cat_name":"Nested catalog"},"t011_obj_serv_op_connpoint":[{"connect_point":"service.example.org/wms"}]}""",
                ).jsonObject
        val config =
            GeoDcatConfig(
                contributorId = "",
                catalogTitle = "",
                catalogDescription = "",
                catalogPublisherName = "",
                catalogPublisherUrl = "",
            )
        val model = GeoDcatMapper.map(record, "test-collection", "nested-1", baseUrl, config)
        val service = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/nested-1")
        val catalog = model.getResource("$baseUrl/ogc/records/collections/test-collection")

        assertEquals("Nested title", service.getProperty(DCTerms.title).string)
        assertTrue(model.contains(service, RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "DataService")))
        assertEquals(
            "http://service.example.org/wms",
            service.getProperty(model.createProperty(GeoDcatVocabulary.DCAT + "endpointURL")).resource.uri,
        )
        assertEquals("Nested catalog", catalog.getProperty(DCTerms.title).string)
    }

    @Test
    fun `blank catalog config falls back to record values without placeholders`() {
        val record =
            Json
                .parseToJsonElement(
                    """{"title":"Flat title","t03_catalogue.cat_name":"Record catalog"}""",
                ).jsonObject
        val config =
            GeoDcatConfig(
                contributorId = "",
                catalogTitle = "",
                catalogDescription = "",
                catalogPublisherName = "",
                catalogPublisherUrl = "",
            )
        val model = GeoDcatMapper.map(record, "test-collection", "flat-2", baseUrl, config)
        val dataset = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/flat-2")
        val catalog = model.getResource("$baseUrl/ogc/records/collections/test-collection")

        assertEquals("Record catalog", catalog.getProperty(DCTerms.title).string)
        assertEquals("Record catalog", catalog.getProperty(DCTerms.description).string)
        assertTrue(!catalog.hasProperty(DCTerms.publisher))
        assertTrue(!catalog.hasProperty(RDFS.comment))
        assertTrue(!dataset.hasProperty(model.createProperty(GeoDcatVocabulary.DCATDE + "contributorID")))
    }

    private fun datasetIdf(): String = javaClass.getResource("/geodcat/dataset-idf.xml")!!.readText()

    private fun replaceTimePeriod(
        idf: String,
        replacement: String,
    ): String =
        Regex("<gml:TimePeriod>.*?</gml:TimePeriod>", setOf(RegexOption.DOT_MATCHES_ALL))
            .replaceFirst(idf, replacement)

    private fun mapDatasetIdf(
        idf: String,
        id: String,
    ) =
        GeoDcatMapper.map(
            Json.parseToJsonElement("""{"idf":${idf.quoteForJson()}}""").jsonObject,
            "test-collection",
            id,
            baseUrl,
        )

    private fun storedDatasetAndServiceRdf(): String =
        """
        <rdf:RDF
            xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
            xmlns:dcat="http://www.w3.org/ns/dcat#"
            xmlns:dct="http://example.org/terms#"
            xmlns:dcterms="http://purl.org/dc/terms/">
            <dcat:Dataset rdf:about="https://data.example.org/dataset/1">
                <dcterms:title>Stored dataset</dcterms:title>
            </dcat:Dataset>
            <dcat:DataService rdf:about="https://data.example.org/service/1">
                <dcterms:title>Stored service</dcterms:title>
            </dcat:DataService>
        </rdf:RDF>
        """.trimIndent()

    private fun serviceIdf(): String = javaClass.getResource("/geodcat/service-idf.xml")!!.readText()

    private fun String.quoteForJson(): String = JsonPrimitive(this).toString()
}
