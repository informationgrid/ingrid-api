# InGrid-API

## Development

Test 
Just run `Application.kt` in your IntelliJ-IDE or call the following gradle command:

```shell
./gradlew -t run
```

For code styling the `ktfmt`-plugin is used. This can be added to IntelliJ IDE and must be activated in the settings afterward.

## Configuration

To configure your project you can edit the file: `src/main/resources/application.yaml`. There you can control which modules shall be used.

The `/dcat-ap` endpoint returns generated DCAT-AP.de RDF/XML for records in all active indices. The optional `query`
parameter accepts an Elasticsearch query-string filter, which is combined with the configured `ktor.dcat.basequery`
(`DCAT_BASEQUERY`). Use `?query=title%3Aexample` to filter results, or `?limit=10&offset=0` to page through them.

## Update dependencies

Use the following command to check for updates:

```shell
./gradlew dependencyUpdates
```

## Release

Create an annotated tag with the release version in the main or support branch, to create a release version.

## Export validation

### RDF

* go to: https://www.itb.ec.europa.eu/shacl/any/upload
* add RDF-file to validator
* add Shape: https://github.com/SEMICeu/DCAT-AP/blob/master/releases/3.0.0/shacl/dcat-ap-SHACL.ttl
* add Shape: https://github.com/GovDataOfficial/DCAT-AP.de-SHACL-Validation/blob/master/validator/resources/v3.0/shapes/dcat-ap-SHACL-DE.ttl

## Further documentation

* [Ktor](https://ktor.io/docs)
* [Ktor OpenAPI](https://docs.ktor.io/server/openapi)
* [Ktor Swagger UI](https://docs.ktor.io/server/swagger-ui)
* * [Koin](https://insert-koin.io/)
