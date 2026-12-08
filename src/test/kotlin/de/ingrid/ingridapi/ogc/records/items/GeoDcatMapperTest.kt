package de.ingrid.ingridapi.ogc.records.items

import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.apache.jena.vocabulary.DCTerms
import org.apache.jena.vocabulary.RDF
import kotlin.test.Test
import kotlin.test.assertEquals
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

        assertTrue(model.contains(dataset, RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "Dataset")))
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
        assertEquals(
            "mailto:contact@example.org",
            contact.getProperty(property(GeoDcatVocabulary.VCARD + "hasEmail")).resource.uri,
        )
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
        assertEquals(
            "2023-12-31",
            dataset
                .getProperty(DCTerms.temporal)
                .resource
                .getProperty(
                    property(GeoDcatVocabulary.DCAT + "endDate"),
                ).literal.string,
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
        val catalogRecord = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/dataset-1#record")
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
    fun `maps service endpoints and operated dataset`() {
        val record = Json.parseToJsonElement("""{"idf":${serviceIdf().quoteForJson()}}""").jsonObject
        val model = GeoDcatMapper.map(record, "test-collection", "service-1", baseUrl)
        val service = model.getResource("$baseUrl/ogc/records/collections/test-collection/items/service-1")

        assertTrue(model.contains(service, RDF.type, model.createResource(GeoDcatVocabulary.DCAT + "DataService")))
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
        val distribution =
            assertNotNull(
                service.getProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "distribution"),
                ),
            ).resource
        assertEquals(
            "http://localhost/documents/flat.zip",
            distribution
                .getProperty(
                    model.createProperty(GeoDcatVocabulary.DCAT + "downloadURL"),
                ).resource.uri,
        )
        assertEquals(
            GeoDcatVocabulary.FILE_TYPE_AUTHORITY + "ZIP",
            distribution.getProperty(DCTerms.format).resource.uri,
        )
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
    fun `blank catalog config falls back to record values and placeholder`() {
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
        assertEquals("TODO: add a catalog description", catalog.getProperty(DCTerms.description).string)
        assertTrue(!catalog.hasProperty(DCTerms.publisher))
        assertTrue(model.contains(catalog, org.apache.jena.vocabulary.RDFS.comment, "TODO: map the catalog publisher"))
        assertTrue(!dataset.hasProperty(model.createProperty(GeoDcatVocabulary.DCATDE + "contributorID")))
    }

    private fun datasetIdf(): String = javaClass.getResource("/geodcat/dataset-idf.xml")!!.readText()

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
