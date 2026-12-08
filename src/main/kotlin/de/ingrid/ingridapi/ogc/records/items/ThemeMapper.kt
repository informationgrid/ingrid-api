package de.ingrid.ingridapi.ogc.records.items

internal object ThemeMapper {
    fun mapThemes(
        categories: List<String>,
        keywords: List<String>,
    ): Set<String> {
        val themes = linkedSetOf<String>()
        categories.map(String::trim).forEach { category ->
            when (category) {
                "farming" -> {
                    themes.addAll(listOf("AGRI", "ENVI"))
                }

                "biota" -> {
                    themes.add("ENVI")
                }

                "boundaries" -> {
                    themes.addAll(listOf("REGI", "GOVE"))
                }

                "climatologyMeteorologyAtmosphere", "climatologyMeteorology Atmosphere" -> {
                    themes.addAll(listOf("ENVI", "TECH"))
                }

                "economy" -> {
                    themes.add("ECON")
                    if ("Energiequellen" in keywords) themes.addAll(listOf("ENER", "ENVI", "TECH"))
                    if ("Mineralische Bodenschätze" in keywords) themes.addAll(listOf("ENVI", "TECH"))
                }

                "elevation" -> {
                    themes.addAll(listOf("ENVI", "GOVE", "TECH"))
                }

                "environment" -> {
                    themes.add("ENVI")
                }

                "geoscientificInformation" -> {
                    themes.addAll(listOf("REGI", "ENVI", "TECH"))
                }

                "health" -> {
                    themes.add("HEAL")
                }

                "imageryBaseMapsEarthCover" -> {
                    themes.addAll(listOf("ENVI", "GOVE", "TECH", "REGI", "AGRI"))
                }

                "intelligenceMilitary" -> {
                    themes.add("JUST")
                }

                "inlandWaters", "oceans" -> {
                    themes.addAll(listOf("ENVI", "TRAN", "AGRI"))
                }

                "location" -> {
                    themes.addAll(listOf("REGI", "GOVE"))
                }

                "planningCadastre" -> {
                    themes.addAll(listOf("REGI", "GOVE"))
                    if ("Flurstücke/Grundstücke" in keywords) themes.add("JUST")
                }

                "society" -> {
                    themes.addAll(listOf("SOCI", "EDUC"))
                }

                "structure" -> {
                    themes.addAll(listOf("REGI", "TRAN"))
                    if ("Produktions- und Industrieanlagen" in keywords) themes.add("ECON")
                    if ("Umweltüberwachung" in keywords) themes.add("ENVI")
                }

                "transportation" -> {
                    themes.add("TRAN")
                }

                "utilitiesCommunication" -> {
                    themes.addAll(listOf("ENER", "ENVI", "GOVE"))
                }
            }
        }
        GeoDcatVocabulary.dataThemes.values
            .filter(keywords::contains)
            .forEach(themes::add)
        return themes
    }
}
