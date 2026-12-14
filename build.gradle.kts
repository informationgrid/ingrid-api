import com.github.benmanes.gradle.versions.updates.DependencyUpdatesTask
import fr.brouillard.oss.gradle.plugins.JGitverPluginExtensionBranchPolicy
import io.ktor.plugin.features.DockerImageRegistry
import org.cyclonedx.Version
import org.cyclonedx.model.Component.Type.APPLICATION

val logbackVersion = project.property("logbackVersion")
val mockkVersion = "1.14.13"

plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
    id("io.ktor.plugin") version "3.6.2"
    id("fr.brouillard.oss.gradle.jgitver") version "0.9.1"
    id("com.diffplug.spotless") version "8.12.0"
    id("org.cyclonedx.bom") version "3.6.1"
    id("io.github.ben-manes.versions") version "0.67.0"
}

group = "de.ingrid.ingridapi"

application {
    mainClass.set("io.ktor.server.netty.EngineMain")

    val isDevelopment: Boolean = project.ext.has("development")
    applicationDefaultJvmArgs = listOf("-Dio.ktor.development=$isDevelopment", "--enable-native-access=ALL-UNNAMED")
}

kotlin {
    jvmToolchain(21)
}

ktor {
    docker {
        jreVersion.set(JavaVersion.VERSION_25)
        customBaseImage.set("bellsoft/liberica-openjre-alpine:25")

        val branchName = System.getenv("BRANCH_NAME").orEmpty()
        val tagName = System.getenv("TAG_NAME").orEmpty()

        val tag =
            if (tagName.isNotEmpty() && !tagName.startsWith("RPM-")) {
                tagName
            } else if (branchName.isNotEmpty()) {
                if (branchName == "main") "latest" else branchName.replace("/", "-")
            } else {
                "???"
            }

        externalRegistry.set(
            DockerImageRegistry.externalRegistry(
                providers.environmentVariable("DOCKER_REGISTRY_CREDS_USR"),
                providers.environmentVariable("DOCKER_REGISTRY_CREDS_PSW"),
                provider { "registry.opencode.de/informationgrid/ingrid-api:$tag" },
            ),
        )
        imageTag.set(tag)
    }
}

jgitver {

    policy(
        closureOf<JGitverPluginExtensionBranchPolicy> {
            pattern = "([main|develop|support].*)"
            transformations = listOf("IGNORE")
        },
    )
    policy(
        closureOf<JGitverPluginExtensionBranchPolicy> {
            pattern = "(\\d+\\.\\d+\\.\\d+)"
            transformations = listOf("IGNORE")
        },
    )
}

val generatedVersionResources = layout.buildDirectory.dir("generated/resources/version")
val generateVersionProperties =
    tasks.register("generateVersionProperties") {
        val version = project.version.toString()
        inputs.property("version", version)
        val versionPropertiesFile = generatedVersionResources.map { it.file("ingrid-api-version.properties") }
        outputs.file(versionPropertiesFile)
        doLast {
            versionPropertiesFile.get().asFile.apply {
                parentFile.mkdirs()
                writeText("version=$version\n")
            }
        }
    }

sourceSets {
    main {
        resources.srcDir(generatedVersionResources)
    }
}

tasks.named("processResources") {
    dependsOn(generateVersionProperties)
}

/*spotless {
    kotlin {
        ktfmt().kotlinlangStyle()
    }
}*/

repositories {
    mavenCentral()
    maven("https://maven.tryformation.com/releases") {
        content {
            includeGroup("com.jillesvangurp")
        }
    }
    // InGrid artifacts (atom-feed-client with the static website of the ATOM download client)
    maven("https://nexus.informationgrid.eu/repository/maven-public") {
        content {
            includeGroup("de.ingrid")
        }
    }
}

configurations.all {
    resolutionStrategy {
//        force("org.slf4j:slf4j-api:2.0.17")
//        force("ch.qos.logback:logback-classic:$logbackVersion")
//        force("ch.qos.logback:logback-core:$logbackVersion")
//        force("com.fasterxml.jackson.core:jackson-core:2.22.3")
    }
}

dependencies {
    // ktor
    implementation("io.ktor:ktor-server-core-jvm")
    implementation("io.ktor:ktor-server-netty-jvm")
    implementation("io.ktor:ktor-server-config-yaml")
    implementation("io.ktor:ktor-server-cors")
    implementation("io.ktor:ktor-server-compression")
    implementation("io.ktor:ktor-server-status-pages")
    implementation("io.ktor:ktor-server-compression-jvm")
    implementation("io.ktor:ktor-server-host-common-jvm")
    implementation("io.ktor:ktor-server-status-pages-jvm")
    implementation("io.ktor:ktor-server-forwarded-header-jvm")

    // support JSON export
    implementation("io.ktor:ktor-server-content-negotiation")
    implementation("io.ktor:ktor-serialization-kotlinx-json")
    // actually useful for tests
    implementation("io.ktor:ktor-client-content-negotiation")

    // openapi / swagger ui (official ktor modules)
    implementation("io.ktor:ktor-server-routing-openapi") // runtime route annotations (describe / hide)
    implementation("io.ktor:ktor-server-openapi") // OpenAPI UI, brings the OpenAPI runtime API
    implementation("io.ktor:ktor-server-swagger") // Swagger UI

    // Admin GUI: server-side HTML via kotlinx.html DSL (no separate template files)
    implementation("io.ktor:ktor-server-html-builder")

    // OAuth2 / BFF for the admin GUI (Keycloak)
    implementation("io.ktor:ktor-server-auth")
    implementation("io.ktor:ktor-server-sessions")
    implementation("io.ktor:ktor-client-core")
    implementation("io.ktor:ktor-client-cio")
    implementation("io.ktor:ktor-client-apache5")

    // elasticsearch-client
    implementation("com.jillesvangurp:search-client:2.11.1")

    // static website of the ATOM download client, served at '/atom' (see atom module)
    implementation("de.ingrid:atom-feed-client:8.0.0")

    // dependency injection (Ktor DI)
    implementation("io.ktor:ktor-server-di")
    // removed Koin dependencies
    testImplementation("io.mockk:mockk:$mockkVersion")

    implementation("ch.qos.logback:logback-classic:$logbackVersion")
    implementation("io.github.oshai:kotlin-logging-jvm:8.0.7")

    // RDF library
    implementation("org.apache.jena:jena-core:6.3.0")
    implementation("org.apache.jena:jena-arq:6.3.0")

    // tests
    testImplementation("io.ktor:ktor-server-tests-jvm:2.3.13")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit")
//    testImplementation("io.ktor:ktor-server-test-host-jvm:2.3.12")
//    testImplementation("org.jetbrains.kotlin:kotlin-test")
}

tasks.cyclonedxDirectBom {
    if (project.hasProperty("devSBOM")) {
        jsonOutput = layout.buildDirectory.file("reports/sbom-dev.json")
    } else {
        jsonOutput = layout.buildDirectory.file("reports/sbom.json")
        // includeConfigs is the list of configuration names to include when generating the BOM (leave empty to include every configuration), regex is supported
        includeConfigs = listOf("runtimeClasspath")
        // skipConfigs is a list of configuration names to exclude when generating the BOM, regex is supported
        skipConfigs = listOf("compileClasspath", "testCompileClasspath")
    }
    projectType = APPLICATION
    schemaVersion = Version.VERSION_17
    componentVersion = rootProject.version.toString()
    xmlOutput.convention(null as RegularFile?)
}

tasks {
    test {
        jvmArgs("--enable-native-access=ALL-UNNAMED")
        ignoreFailures = true
    }
}

// https://github.com/ben-manes/gradle-versions-plugin
tasks.withType<DependencyUpdatesTask> {
    rejectVersionIf {
        isNonStable(candidate.version)
    }
}

fun isNonStable(version: String): Boolean {
    val stableKeyword = listOf("RELEASE", "FINAL", "GA").any { version.uppercase().contains(it) }
    val regex = "^[0-9,.v-]+(-r)?$".toRegex()
    val isStable = stableKeyword || regex.matches(version)
    return isStable.not()
}
