package de.ingrid.ingridapi.portal

import kotlinx.serialization.json.JsonPrimitive

val getCatalogsQuery =
    """
    {
      "size": 0,
      "aggs": {
        "catalogs": {
          "terms": {
            "field": "_index",
            "exclude": ["ingrid_meta"],
            "size": 100
            
          },
          "aggs": {
            "info": {
              "top_hits": {
                "size": 1,
                "_source": {
                  "include": [
                    "metadata.datasource.name", "metadata.partner", "metadata.provider", "metadata.data_type"
                  ]
                }
              }
            }
          }
        }
      }
    }
    """.trimIndent()

// TODO: verify that ingrid.parent_identifier is mapped as keyword in the index, otherwise the
//  term queries and the terms aggregation below have to use a keyword sub-field.
fun getHierarchy(
    index: String,
    parent: String? = null,
): String =
    if (parent == null) {
        //language=JSON
        """
        {
          "size": 1000,
          "query": {
            "bool": {
              "filter": [
                {
                  "term": {
                    "_index": ${JsonPrimitive(index)}
                  }
                }
              ],
              "should": [
                {
                  "bool": {
                    "must_not": {
                      "exists": {
                        "field": "ingrid.parent_identifier"
                      }
                    }
                  }
                },
                {
                  "term": {
                    "ingrid.parent_identifier": ""
                  }
                }
              ],
              "minimum_should_match": 1
            }
          }
        }
        """.trimIndent()
    } else {
        //language=JSON
        """
        {
          "size": 1000,
          "query": {
            "bool": {
              "filter": [
                {
                  "term": {
                    "_index": ${JsonPrimitive(index)}
                  }
                },
                {
                  "term": {
                    "ingrid.parent_identifier": ${JsonPrimitive(parent)}
                  }
                }
              ]
            }
          }
        }
        """.trimIndent()
    }

/**
 * Counts the children of the given documents. The new index format does not contain a list of
 * children, so the documents referencing the given ids as `ingrid.parent_identifier` are
 * aggregated.
 */
fun getChildrenCount(
    index: String,
    parentIds: Collection<String>,
): String =
    //language=JSON
    """
    {
      "size": 0,
      "query": {
        "bool": {
          "filter": [
            {
              "term": {
                "_index": ${JsonPrimitive(index)}
              }
            },
            {
              "terms": {
                "ingrid.parent_identifier": [${parentIds.joinToString(",") { JsonPrimitive(it).toString() }}]
              }
            }
          ]
        }
      },
      "aggs": {
        "children": {
          "terms": {
            "field": "ingrid.parent_identifier",
            "size": ${parentIds.size.coerceAtLeast(1)}
          }
        }
      }
    }
    """.trimIndent()
