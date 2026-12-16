package de.ingrid.ingridapi.portal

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
                    "collection.name", "t03_catalogue.cat_name", "dataSourceName","partner", "plugId", "datatype"
                  ]
                }
              }
            }
          }
        }
      }
    }
    """.trimIndent()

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
                    "_index": "$index"
                  }
                }
              ],
              "must": [
                {
                  "bool": {
                    "should": [
                      {
                        "bool": {
                          "must": [
                            {
                              "term": {
                                "datatype": "address"
                              }
                            },
                            {
                              "bool": {
                                "should": [
                                  {
                                    "bool": {
                                      "must_not": {
                                        "exists": {
                                          "field": "parent.address_node.addr_uuid"
                                        }
                                      }
                                    }
                                  },
                                  {
                                    "term": {
                                      "parent.address_node.addr_uuid": ""
                                    }
                                  }
                                ],
                                "minimum_should_match": 1
                              }
                            }
                          ],
                          "must_not": [
                            {
                              "exists": {
                                "field": "parent.object_node.obj_uuid"
                              }
                            }
                          ]
                        }
                      },
                      {
                        "bool": {
                          "must_not": [
                            {
                              "exists": {
                                "field": "parent.address_node.addr_uuid"
                              }
                            },
                            {
                              "term": {
                                "datatype": "address"
                              }
                            }
                          ],
                          "must": [
                            {
                              "bool": {
                                "should": [
                                  {
                                    "bool": {
                                      "must_not": {
                                        "exists": {
                                          "field": "parent.object_node.obj_uuid"
                                        }
                                      }
                                    }
                                  },
                                  {
                                    "term": {
                                      "parent.object_node.obj_uuid": ""
                                    }
                                  }
                                ],
                                "minimum_should_match": 1
                              }
                            }
                          ]
                        }
                      }
                    ],
                    "minimum_should_match": 1
                  }
                }
              ]
            }
          }
        }
        """.trimIndent()
    } else {
        """
        {
          "size": 1000,
          "query": {
            "bool": {
              "filter": [
                {
                  "term": {
                    "_index": "$index"
                  }
                }
              ],
              "must": {
                "bool": {
                  "should": [
                    {
                      "term": {
                        "parent.object_node.obj_uuid": "$parent"
                      }
                    },
                    {
                      "term": {
                        "parent.address_node.addr_uuid": "$parent"
                      }
                    }
                  ],
                  "minimum_should_match": 1
                }
              }
            }
          }
        }
        """.trimIndent()
    }

const val AGG_OBJECT_PARENTS = "objectParents"
const val AGG_ADDRESS_PARENTS = "addressParents"

/**
 * Query to find out which of the given documents have children in the index. Children reference their parent
 * via "parent.object_node.obj_uuid" (datasets) or "parent.address_node.addr_uuid" (addresses), so the
 * aggregation buckets contain exactly the UUIDs (out of [uuids]) that have at least one child.
 */
fun getHierarchyChildrenQuery(
    index: String,
    uuids: Collection<String>,
): String {
    val uuidArray = uuids.joinToString(",", "[", "]") { "\"$it\"" }
    val size = uuids.size.coerceAtLeast(1)
    return """
        {
          "size": 0,
          "query": {
            "bool": {
              "filter": [
                {
                  "term": {
                    "_index": "$index"
                  }
                },
                {
                  "bool": {
                    "should": [
                      { "terms": { "parent.object_node.obj_uuid": $uuidArray } },
                      { "terms": { "parent.address_node.addr_uuid": $uuidArray } }
                    ],
                    "minimum_should_match": 1
                  }
                }
              ]
            }
          },
          "aggs": {
            "$AGG_OBJECT_PARENTS": {
              "terms": {
                "field": "parent.object_node.obj_uuid",
                "include": $uuidArray,
                "size": $size
              }
            },
            "$AGG_ADDRESS_PARENTS": {
              "terms": {
                "field": "parent.address_node.addr_uuid",
                "include": $uuidArray,
                "size": $size
              }
            }
          }
        }
        """.trimIndent()
}
