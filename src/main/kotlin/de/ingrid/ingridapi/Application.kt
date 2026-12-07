package de.ingrid.ingridapi

import de.ingrid.ingridapi.admin.configureAdminRouting
import de.ingrid.ingridapi.atom.configureAtomRouting
import de.ingrid.ingridapi.dcatap.configureDcatApRouting
import de.ingrid.ingridapi.ogc.records.configureOgcRecordsRouting
import de.ingrid.ingridapi.opensearch.configureOpenSearchRouting
import de.ingrid.ingridapi.plugins.configureCompression
import de.ingrid.ingridapi.plugins.configureCors
import de.ingrid.ingridapi.plugins.configureDi
import de.ingrid.ingridapi.plugins.configureSerialization
import de.ingrid.ingridapi.plugins.configureStatusPages
import de.ingrid.ingridapi.plugins.configureSwagger
import de.ingrid.ingridapi.portal.configurePortalRouting
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.netty.EngineMain
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import de.ingrid.ingridapi.plugins.security as configureSecurity

fun main(args: Array<String>): Unit = EngineMain.main(args)

fun Application.base() {
    install(XForwardedHeaders) {
        useFirstProxy()
    }
    configureDi()
    configureSerialization()
    configureCompression()
    configureCors()

    configureStatusPages()
    configureSwagger()
    configureBaseRoutes()
}

fun Application.portal() {
    configurePortalRouting()
}

fun Application.ogcRecords() {
    configureOgcRecordsRouting()
}

fun Application.openSearch() {
    configureOpenSearchRouting()
}

fun Application.atom() {
    configureAtomRouting()
}

fun Application.dcatAp() {
    configureDcatApRouting()
}

fun Application.admin() {
    configureAdminRouting()
}

fun Application.security() {
    configureSecurity()
}
