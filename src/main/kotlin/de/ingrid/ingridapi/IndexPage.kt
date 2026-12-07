package de.ingrid.ingridapi

import kotlinx.html.HTML
import kotlinx.html.a
import kotlinx.html.article
import kotlinx.html.body
import kotlinx.html.div
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.head
import kotlinx.html.header
import kotlinx.html.hr
import kotlinx.html.li
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.nav
import kotlinx.html.p
import kotlinx.html.style
import kotlinx.html.styleLink
import kotlinx.html.title
import kotlinx.html.ul
import kotlinx.html.unsafe

fun HTML.renderIndexPage(root: String) {
    attributes["data-theme"] = "light"
    head {
        meta(charset = "utf-8")
        meta(name = "viewport", content = "width=device-width, initial-scale=1")
        title("InGrid API")
        styleLink("https://cdn.jsdelivr.net/npm/@picocss/pico@2/css/pico.min.css")
        style {
            unsafe {
                +
                    """
                    :root {
                        --pico-primary: #1565c0;
                    }
                    body { background-color: #f4f7f9; }
                    main { padding-top: 3rem; padding-bottom: 3rem; }
                    .api-card {
                        margin-bottom: 2rem;
                        padding: 1.5rem;
                        border-left: 6px solid var(--pico-primary);
                        box-shadow: var(--pico-card-box-shadow);
                    }
                    .api-card h2 { margin-top: 0; margin-bottom: 0.5rem; }
                    .api-links { display: flex; gap: 1rem; margin-top: 1.25rem; }
                    .footer { margin-top: 3rem; text-align: center; color: var(--pico-muted-color); }
                    .footer .version { color: #a0a6ae; font-size: 0.875rem; }
                    """.trimIndent()
            }
        }
    }
    body {
        main(classes = "container") {
            header {
                h1 { +"InGrid API" }
                p {
                    +"Welcome to the InGrid API services. Below you can find the available APIs and their documentation."
                }
                p { +"Version: ${AppVersion.value}" }
            }

            article(classes = "api-card") {
                h2 { +"Portal API" }
                p {
                    +"This API is used by the InGrid Portal to retrieve data, providing access to catalogs and search functionality."
                }
                div(classes = "api-links") {
                    a(href = "$root/portal", classes = "button outline") { +"Swagger UI" }
                }
            }

            article(classes = "api-card") {
                h2 { +"OGC API - Records" }
                p {
                    +"OGC API Records endpoints as specified by OGC. Provides discovery and access to metadata records describing geospatial data and services."
                }
                div(classes = "api-links") {
                    a(href = "$root/ogc/records", classes = "button") { +"Landing Page" }
                    a(href = "$root/ogc/records/swagger", classes = "button outline") { +"Swagger UI" }
                }
            }

            article(classes = "api-card") {
                h2 { +"OpenSearch API" }
                p {
                    +"OpenSearch 1.1 interface to search the InGrid data space. Returns results as RSS 2.0 with OpenSearch response elements and InGrid extensions."
                }
                div(classes = "api-links") {
                    a(href = "$root/opensearch/swagger", classes = "button") { +"Swagger UI" }
                    a(href = "$root/opensearch/descriptor", classes = "button outline") { +"Description Document" }
                }
            }

            article(classes = "api-card") {
                h2 { +"ATOM Download Service" }
                p {
                    +"INSPIRE ATOM Download Service interface to the InGrid data space. Lists download services as Atom feeds and provides the download links of their datasets."
                }
                div(classes = "api-links") {
                    a(href = "$root/atom/", classes = "button") { +"ATOM-Feed-Client" }
                    a(href = "$root/atom/swagger", classes = "button outline") { +"Swagger UI" }
                    a(href = "$root/atom/service-list", classes = "button outline") { +"Service Feed List" }
                }
            }

            article(classes = "api-card") {
                h2 { +"DCAT-AP.de API" }
                p {
                    +"Generated DCAT-AP.de RDF/XML documents from active indices, optionally filtered by a query string."
                }
                div(classes = "api-links") {
                    a(href = "$root/dcat-ap", classes = "button") { +"RDF/XML" }
                    a(href = "$root/dcat-ap/swagger", classes = "button outline") { +"Swagger UI" }
                }
            }

            div(classes = "footer") {
                hr {}
                nav {
                    ul {
                        li { a(href = "$root/admin") { +"Administration" } }
                    }
                    ul {
                        li(classes = "version") { +"Version: ${AppVersion.value}" }
                    }
                }
            }
        }
    }
}
