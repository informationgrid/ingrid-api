package de.ingrid.ingridapi.ogc.records.items

internal object GeoDcatVocabulary {
    const val DCAT = "http://www.w3.org/ns/dcat#"
    const val DCT = "http://purl.org/dc/terms/"
    const val HYDRA = "http://www.w3.org/ns/hydra/core#"
    const val DCATDE = "http://dcat-ap.de/def/dcatde/"
    const val DCATAP = "http://data.europa.eu/r5r/"
    const val GEODCATAP = "http://data.europa.eu/930/def/geodcat-ap#"
    const val ADMS = "http://www.w3.org/ns/adms#"
    const val FOAF = "http://xmlns.com/foaf/0.1/"
    const val VCARD = "http://www.w3.org/2006/vcard/ns#"
    const val LOCN = "http://www.w3.org/ns/locn#"
    const val GEO = "http://www.opengis.net/ont/geosparql#"
    const val SKOS = "http://www.w3.org/2004/02/skos/core#"
    const val PROV = "http://www.w3.org/ns/prov#"
    const val XSD = "http://www.w3.org/2001/XMLSchema#"
    const val RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
    const val RDFS = "http://www.w3.org/2000/01/rdf-schema#"

    const val LANGUAGE_AUTHORITY = "http://publications.europa.eu/resource/authority/language/"
    const val FREQUENCY_AUTHORITY = "http://publications.europa.eu/resource/authority/frequency/"
    const val FILE_TYPE_AUTHORITY = "http://publications.europa.eu/resource/authority/file-type/"
    const val DATA_THEME_AUTHORITY = "http://publications.europa.eu/resource/authority/data-theme/"
    const val RESOURCE_TYPE_AUTHORITY = "http://inspire.ec.europa.eu/metadata-codelist/ResourceType/"
    const val SPATIAL_SERVICE_TYPE_AUTHORITY = "http://inspire.ec.europa.eu/metadata-codelist/SpatialDataServiceType/"
    const val HVD_LEGISLATION = "http://data.europa.eu/eli/reg_impl/2023/138/oj"

    val languages =
        mapOf(
            "aar" to "AAR",
            "abk" to "ABK",
            "afr" to "AFR",
            "amh" to "AMH",
            "ara" to "ARA",
            "arm" to "HYE",
            "hye" to "HYE",
            "aze" to "AZE",
            "baq" to "EUS",
            "eus" to "EUS",
            "bel" to "BEL",
            "ben" to "BEN",
            "bos" to "BOS",
            "bul" to "BUL",
            "cat" to "CAT",
            "chi" to "ZHO",
            "zho" to "ZHO",
            "hrv" to "HRV",
            "cze" to "CES",
            "ces" to "CES",
            "dan" to "DAN",
            "dut" to "NLD",
            "nld" to "NLD",
            "eng" to "ENG",
            "est" to "EST",
            "fin" to "FIN",
            "fre" to "FRA",
            "fra" to "FRA",
            "geo" to "KAT",
            "kat" to "KAT",
            "ger" to "DEU",
            "deu" to "DEU",
            "gre" to "ELL",
            "ell" to "ELL",
            "heb" to "HEB",
            "hin" to "HIN",
            "hun" to "HUN",
            "ice" to "ISL",
            "isl" to "ISL",
            "ind" to "IND",
            "gle" to "GLE",
            "ita" to "ITA",
            "jpn" to "JPN",
            "kor" to "KOR",
            "lav" to "LAV",
            "lit" to "LIT",
            "ltz" to "LTZ",
            "mac" to "MKD",
            "mkd" to "MKD",
            "may" to "MSA",
            "msa" to "MSA",
            "mlt" to "MLT",
            "nor" to "NOR",
            "per" to "FAS",
            "fas" to "FAS",
            "pol" to "POL",
            "por" to "POR",
            "rum" to "RON",
            "ron" to "RON",
            "rus" to "RUS",
            "scc" to "SRP",
            "srp" to "SRP",
            "slo" to "SLK",
            "slk" to "SLK",
            "slv" to "SLV",
            "spa" to "SPA",
            "swe" to "SWE",
            "tha" to "THA",
            "tur" to "TUR",
            "ukr" to "UKR",
            "vie" to "VIE",
            "aa" to "AAR",
            "ab" to "ABK",
            "af" to "AFR",
            "am" to "AMH",
            "ar" to "ARA",
            "hy" to "HYE",
            "az" to "AZE",
            "eu" to "EUS",
            "be" to "BEL",
            "bn" to "BEN",
            "bs" to "BOS",
            "bg" to "BUL",
            "ca" to "CAT",
            "zh" to "ZHO",
            "hr" to "HRV",
            "cs" to "CES",
            "da" to "DAN",
            "nl" to "NLD",
            "en" to "ENG",
            "et" to "EST",
            "fi" to "FIN",
            "fr" to "FRA",
            "ka" to "KAT",
            "de" to "DEU",
            "el" to "ELL",
            "he" to "HEB",
            "hi" to "HIN",
            "hu" to "HUN",
            "is" to "ISL",
            "id" to "IND",
            "ga" to "GLE",
            "it" to "ITA",
            "ja" to "JPN",
            "ko" to "KOR",
            "lv" to "LAV",
            "lt" to "LIT",
            "lb" to "LTZ",
            "mk" to "MKD",
            "ms" to "MSA",
            "mt" to "MLT",
            "no" to "NOR",
            "fa" to "FAS",
            "pl" to "POL",
            "pt" to "POR",
            "ro" to "RON",
            "ru" to "RUS",
            "sr" to "SRP",
            "sk" to "SLK",
            "sl" to "SLV",
            "es" to "SPA",
            "sv" to "SWE",
            "th" to "THA",
            "tr" to "TUR",
            "uk" to "UKR",
            "vi" to "VIE",
        )

    val frequencies =
        mapOf(
            "continual" to "CONT",
            "daily" to "DAILY",
            "weekly" to "WEEKLY",
            "fortnightly" to "BIWEEKLY",
            "monthly" to "MONTHLY",
            "quarterly" to "QUARTERLY",
            "biannually" to "ANNUAL_2",
            "annually" to "ANNUAL",
            "asneeded" to "AS_NEEDED",
            "irregular" to "IRREG",
            "notplanned" to "NEVER",
            "unknown" to "UNKNOWN",
        )

    val partyProperties =
        mapOf(
            "originator" to "originator",
            "custodian" to "custodian",
            "distributor" to "distributor",
            "resourceprovider" to "resourceProvider",
            "processor" to "processor",
            "principleinvestigator" to "principalInvestigator",
            "principalinvestigator" to "principalInvestigator",
            "user" to "user",
        )

    val fileTypes =
        mapOf(
            "csv" to "CSV",
            "application/vnd.ms-excel" to "XLS",
            "xls" to "XLS",
            "xlsx" to "XLSX",
            "json" to "JSON",
            "geojson" to "GEOJSON",
            "xml" to "XML",
            "gml" to "GML",
            "pdf" to "PDF",
            "zip" to "ZIP",
            "shp" to "SHP",
            "shape" to "SHP",
            "tiff" to "TIFF",
            "tif" to "TIFF",
            "jpeg" to "JPEG",
            "jpg" to "JPEG",
            "png" to "PNG",
            "html" to "HTML",
            "text/csv" to "CSV",
            "application/json" to "JSON",
            "application/pdf" to "PDF",
            "application/zip" to "ZIP",
            "application/xml" to "XML",
            "application/gml+xml" to "GML",
            "application/geopackage+sqlite3" to "GEOPACKAGE",
        )

    val dataThemes =
        mapOf(
            "agri" to "AGRI",
            "economy" to "ECON",
            "educ" to "EDUC",
            "energy" to "ENER",
            "envi" to "ENVI",
            "gove" to "GOVE",
            "health" to "HEAL",
            "intr" to "INTR",
            "just" to "JUST",
            "op_dat_pro" to "TECH",
            "regi" to "REGI",
            "society" to "SOCI",
            "transport" to "TRAN",
        )
}
