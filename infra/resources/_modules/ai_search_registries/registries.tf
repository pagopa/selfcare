###############################################################################
# Common analyzers/tokenizers locals
###############################################################################
locals {
  autocomplete_analyzers = [
    {
      "name"         = "autocomplete_analyzer"
      "@odata.type"  = "#Microsoft.Azure.Search.CustomAnalyzer"
      "tokenizer"    = "autocomplete_tokenizer"
      "tokenFilters" = ["lowercase", "asciifolding"]
    },
    {
      "name"         = "autocomplete_search_analyzer"
      "@odata.type"  = "#Microsoft.Azure.Search.CustomAnalyzer"
      "tokenizer"    = "lowercase"
      "tokenFilters" = ["lowercase", "asciifolding"]
    }
  ]

  autocomplete_tokenizers = [
    {
      "name"        = "autocomplete_tokenizer"
      "@odata.type" = "#Microsoft.Azure.Search.EdgeNGramTokenizer"
      "minGram"     = 3
      "maxGram"     = 10
      "tokenChars"  = ["letter", "digit"]
    }
  ]
}

###############################################################################
# ANAC stations index
# Key = codiceFiscaleGestore, left-padded to 11 characters
# The source has no update date: documents are always re-indexed.
###############################################################################
resource "restapi_object" "station_index" {
  provider     = restapi.search
  query_string = "api-version=${var.api_version}"
  id_attribute = "name"
  path         = "/indexes"

  lifecycle {
    ignore_changes = [data, api_data, api_response]
  }

  data = jsonencode({
    "name" : "station-index-${var.domain}",
    "analyzers" : local.autocomplete_analyzers,
    "tokenizers" : local.autocomplete_tokenizers,
    "fields" : [
      {
        "name" : "id",
        "type" : "Edm.String",
        "key" : true,
        "searchable" : false,
        "filterable" : true,
        "sortable" : true,
        "facetable" : false,
        "retrievable" : true
      },
      {
        "name" : "originId",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : true,
        "sortable" : true,
        "facetable" : false,
        "retrievable" : true
      },
      {
        "name" : "taxCode",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : true,
        "filterable" : true,
        "sortable" : true,
        "facetable" : false,
        "retrievable" : true,
        "analyzer" : "standard.lucene"
      },
      {
        "name" : "description",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : true,
        "filterable" : false,
        "sortable" : true,
        "facetable" : false,
        "retrievable" : true,
        "indexAnalyzer" : "autocomplete_analyzer",
        "searchAnalyzer" : "autocomplete_search_analyzer"
      },
      {
        "name" : "digitalAddress",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : false,
        "sortable" : false,
        "facetable" : false,
        "retrievable" : true
      },
      {
        "name" : "anacEngaged",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : true,
        "sortable" : false,
        "facetable" : true,
        "retrievable" : true
      },
      {
        "name" : "anacEnabled",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : true,
        "sortable" : false,
        "facetable" : true,
        "retrievable" : true
      },
      {
        "name" : "origin",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : true,
        "sortable" : false,
        "facetable" : true,
        "retrievable" : true
      }
    ]
  })
}

###############################################################################
# IVASS insurance companies index
# Key = CODICE_IVASS
# The source has no update date: documents are always re-indexed.
###############################################################################
resource "restapi_object" "insurance_company_index" {
  provider     = restapi.search
  query_string = "api-version=${var.api_version}"
  id_attribute = "name"
  path         = "/indexes"

  lifecycle {
    ignore_changes = [data, api_data, api_response]
  }

  data = jsonencode({
    "name" : "insurance-company-index-${var.domain}",
    "analyzers" : local.autocomplete_analyzers,
    "tokenizers" : local.autocomplete_tokenizers,
    "fields" : [
      {
        "name" : "id",
        "type" : "Edm.String",
        "key" : true,
        "searchable" : false,
        "filterable" : true,
        "sortable" : true,
        "facetable" : false,
        "retrievable" : true
      },
      {
        "name" : "originId",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : true,
        "sortable" : true,
        "facetable" : false,
        "retrievable" : true
      },
      {
        "name" : "taxCode",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : true,
        "filterable" : true,
        "sortable" : true,
        "facetable" : false,
        "retrievable" : true,
        "analyzer" : "standard.lucene"
      },
      {
        "name" : "description",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : true,
        "filterable" : false,
        "sortable" : true,
        "facetable" : false,
        "retrievable" : true,
        "indexAnalyzer" : "autocomplete_analyzer",
        "searchAnalyzer" : "autocomplete_search_analyzer"
      },
      {
        "name" : "digitalAddress",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : false,
        "sortable" : false,
        "facetable" : false,
        "retrievable" : true
      },
      {
        "name" : "workType",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : true,
        "sortable" : false,
        "facetable" : true,
        "retrievable" : true
      },
      {
        "name" : "registerType",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : true,
        "sortable" : false,
        "facetable" : true,
        "retrievable" : true
      },
      {
        "name" : "address",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : false,
        "sortable" : false,
        "facetable" : false,
        "retrievable" : true
      },
      {
        "name" : "origin",
        "type" : "Edm.String",
        "key" : false,
        "searchable" : false,
        "filterable" : true,
        "sortable" : false,
        "facetable" : true,
        "retrievable" : true
      }
    ]
  })
}
