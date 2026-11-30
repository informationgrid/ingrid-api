package de.ingrid.ingridapi.ogc.records.items

import io.ktor.server.config.ApplicationConfig

internal data class GeoDcatConfig(
    val contributorId: String = "http://dcat-ap.de/def/contributors/NUMIS",
    val catalogTitle: String = "NUMIS",
    val catalogDescription: String = "Das niedersächsiche Umweltportal",
    val catalogPublisherName: String = "MU_Niedersachsen",
    val catalogPublisherUrl: String = "https://numis.niedersachsen.de",
) {
    companion object {
        fun from(config: ApplicationConfig): GeoDcatConfig {
            val defaults = GeoDcatConfig()
            return GeoDcatConfig(
                contributorId =
                    config.propertyOrNull("ktor.dcat.contributor_id")?.getString() ?: defaults.contributorId,
                catalogTitle =
                    config.propertyOrNull("ktor.dcat.catalog.title")?.getString() ?: defaults.catalogTitle,
                catalogDescription =
                    config.propertyOrNull("ktor.dcat.catalog.description")?.getString() ?: defaults.catalogDescription,
                catalogPublisherName =
                    config.propertyOrNull("ktor.dcat.catalog.publisher.name")?.getString() ?: defaults.catalogPublisherName,
                catalogPublisherUrl =
                    config.propertyOrNull("ktor.dcat.catalog.publisher.url")?.getString() ?: defaults.catalogPublisherUrl,
            )
        }
    }
}