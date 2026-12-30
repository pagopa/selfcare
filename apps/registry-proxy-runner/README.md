# Registry Proxy Runner

Quarkus microservice that runs as a scheduled job (4 times a day, every 6 hours) to feed Azure AI
Search indexes with IPA (institutions, AOO, UO, categories), ANAC stations and IVASS insurance
companies data.

## What it does

1. Fetches IPA institution CSV data from `indicepa.gov.it`
2. Compares each institution's `updateDate` with the value stored in the AI Search index
3. Indexes only new or updated institutions in batches of 1000
4. Reads the ANAC stations CSV from Blob Storage and downloads the IVASS ZIP. IVASS falls back to
   `ivass-data.csv` in Blob Storage when the HTTP source is unavailable or invalid. Having no update
   date, ANAC and IVASS documents are always re-indexed
5. Deletes from each index the documents no longer present in the source

## Build & Run

```bash
# Build
mvn -f apps/registry-proxy-runner/pom.xml clean package

# Dev mode
mvn -f apps/registry-proxy-runner/pom.xml quarkus:dev

# Run
java -jar apps/registry-proxy-runner/target/quarkus-app/quarkus-run.jar
```

## Configuration

| Property                                  | Env Variable                         | Default                                           |
|-------------------------------------------|--------------------------------------|---------------------------------------------------|
| `scheduler.ipa-index.cron`                | -                                    | `0 0 0/6 * * ?`                                   |
| `quarkus.rest-client.ipa-open-data.url`   | `IPA_OPEN_DATA_URL`                  | `https://indicepa.gov.it/ipa-dati/datastore/dump` |
| `quarkus.rest-client.azure-ai-search.url` | `AZURE_SEARCH_BASE_URL`              | -                                                 |
| `azure-ai-search.api-key`                 | `AZURE_SEARCH_API_KEY`               | -                                                 |
| `azure-ai-search.index-name`              | `AZURE_SEARCH_IPA_INSTITUTION_INDEX` | `ipa-institution-index-ar`                        |
| `anac.blob.container-name`                | `ANAC_BLOB_CONTAINER_REF`            | `$web`                                            |
| `anac.blob.file-name`                     | `BLOB_ANAC_FILENAME`                 | `anac-data.csv`                                   |
| `ivass.url` (host)                        | `IVASS_BASE_URL`                     | `https://infostat-ivass.bancaditalia.it`          |
| `ivass.source`                            | `IVASS_SOURCE`                       | `auto` (`http`, `blob`, or `auto`)                 |
| `ivass.blob.container-name`               | `IVASS_BLOB_CONTAINER_REF`           | `$web`                                            |
| `ivass.blob.file-name`                    | `BLOB_IVASS_FILENAME`                | `ivass-data.csv`                                  |
| `azure-ai-search.station.index-name`      | `AZURE_SEARCH_STATION_INDEX`         | `station-index-ar`                                |
| `azure-ai-search.insurance-company.index-name` | `AZURE_SEARCH_INSURANCE_COMPANY_INDEX` | `insurance-company-index-ar`               |
| `azure-ai-search.api-version`             | `AZURE_SEARCH_API_VERSION`           | `2023-11-01`                                      |
