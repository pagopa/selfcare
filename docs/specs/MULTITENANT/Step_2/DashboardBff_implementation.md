# dashboard-bff: multitenant readiness

Obiettivo: lo stesso codice di `dashboard-bff` serve AR e PNPG scegliendo le risorse dal tenant della
richiesta, come già fatto in `institution-ms` (registry `selc-commons-tenant`). Come per
`institution-ms`, i deployment `-ar` / `-pnpg` restano separati e ogni stack Terraform registra solo il
proprio tenant.

Stato: **implementato** (SELC-9729). Il BFF non ha un database: rispetto a `institution-ms` non servono
la parte Mongo, l'ownership dei documenti e il backfill.

## Cosa è stato fatto

### 1. Dipendenze e bootstrap

- `selc-commons.version` da 2.10.0 a **2.25.0** e nuova dipendenza `selc-commons-tenant`.
- `config/DashboardTenantConfig` carica `config/tenant-config.properties` e importa
  `TenantConfiguration` e `TenantStorageConfiguration`. Il `@PropertySource` è sulla stessa classe
  degli `@Import`, così `tenant.storage.enabled` è visibile quando viene valutata la condizione.
- Proprietà: `tenant.supported-tenants` (`TENANT_SUPPORTED_TENANTS`, default `AR`), `tenant.default`
  (`TENANT_DEFAULT`), `tenant.storage.mandatory-keys=products,institution-logos`,
  `tenant.user-registry.mandatory-tenants`, `tenant.registry.json` (`SELFCARE_TENANT_DATA_ISOLATION`)
  e **`tenant.mongodb.required=false`**, senza la quale l'avvio fallisce.

### 2. Tenant e JWT

- Con il bean `TenantContext`, il filtro JWT di `selc-commons-web`:
  - verifica il token con la chiave del tenant presa dal registry (`jwt.publicKeyEnvVar`), altrimenti 401;
  - risponde 400 se `X-Tenant-Id` è duplicato o diverso dal claim `tenant_id`;
  - assegna `TENANT_DEFAULT` ai token SPID senza claim (PNPG nello stack PNPG).
- `TenantJwtConfigurationValidator` (come in `institution-ms`) blocca l'avvio se un tenant supportato
  non ha la chiave.
- Decisione: `JWT_ISSUER=SPID` resta nelle env degli stack PNPG. Non è stato spostato in
  `jwt.issuers` del registry perché quella sezione impone anche RS256 e `exp`, cioè un comportamento
  diverso da oggi.

### 3. Inoltro del tenant ai servizi a valle

- In 2.25.0 `AuthorizationHeaderInterceptor` di `selc-commons-connector-rest`, già importato da tutti i
  9 client interni, inoltra `X-Tenant-Id` da `TenantContext` e fallisce se il tenant manca.
  `TenantHeaderInterceptor`, che inoltrava l'header grezzo, è stato quindi rimosso.
- PDV e back-office pagoPA non ricevono l'header.

### 4. Catalogo prodotti

- `config/TenantProductCatalogService` (derivato da quello di `institution-ms`): una cache
  `ProductServiceCacheable` per tenant, storage key `products`. I servizi che usano `ProductService`
  non cambiano.
- Come in `institution-ms`, le chiamate non sono sincronizzate. `ProductServiceCacheable`
  controlla `lastModified` via HTTP a ogni lettura, e un lock metterebbe in coda tutte le letture del
  tenant dietro quella chiamata. Si mantiene il comportamento precedente: in caso di race, al massimo
  il catalogo viene ricaricato due volte.
- Rimossi `productBlobClient`, i campi storage di `DashboardConfig` e le env `PRODUCT_*`.

### 5. Loghi delle istituzioni

- `AzureBlobClient` carica i loghi con `clientForCurrentTenant("institution-logos")`.
- Rimossi `AzureStorageConfig`, `azure-storage-config.properties` e le env `WEB_*` / `BLOB_*`.

### 6. PDV

- `UserRegistryAuthInterceptor` imposta `x-api-key` con `userRegistry.apiKeyEnvVar` del tenant.
- Rimosso l'header statico `USERVICE_USER_REGISTRY_API_KEY`.

### 7. Token exchange e 8. Zendesk

- Sezioni applicative nello stesso JSON del registry (ignorate da `TenantRegistry`), lette e validate
  all'avvio da `tenant/DashboardTenantSettings`:

  ```json
  "tokenExchange": { "issuer": "...", "privateKeyEnvVar": "...", "kidEnvVar": "...", "billingUrl": "...", "billingAudience": "..." },
  "support": { "apiKeyEnvVar": "...", "redirectUri": "...", "organization": "..." }
  ```

- `ExchangeTokenServiceV2` firma con chiave, `kid` e issuer del tenant e usa URL/audience di
  fatturazione del tenant. `JWT_TOKEN_EXCHANGE_DURATION` resta globale.
- `SupportServiceImpl` usa chiave, `redirectUri` e `organization` Zendesk del tenant.
  `SUPPORT_API_ZENDESK_ACTION_URI` resta globale.
- Correzioni emerse durante il lavoro:
  - `jwtService.getClaims(token)` senza tenant fallisce con il registry attivo: ora riceve il tenant corrente;
  - la chiamata IAM dei permessi back-office admin passava `tenantId="AR"` fisso, che con header PNPG
    sarebbe rifiutato da IAM (`EffectiveTenant`): ora usa il tenant corrente.

### 9. Health / readiness

- `productBlobStorageReadiness` e `institutionLogoBlobStorageReadiness` verificano lo storage di ogni
  tenant supportato.

### 10. Terraform (6 stack `infra/resources/dashboard-bff/*`)

- Nuove env: `TENANT_SUPPORTED_TENANTS`, `TENANT_DEFAULT` (il tenant dello stack),
  `SELFCARE_TENANT_DATA_ISOLATION` (`jsonencode`), `PRODUCTS_STORAGE_CLIENT_ID_<T>`,
  `INSTITUTION_LOGOS_STORAGE_CLIENT_ID_<T>`.
- Secret rinominati per tenant, con gli stessi secret di Key Vault: `JWT_PUBLIC_KEY_<T>`,
  `USER_REGISTRY_API_KEY_<T>`, `JWT_TOKEN_EXCHANGE_PRIVATE_KEY_<T>`, `JWT_TOKEN_EXCHANGE_KID_<T>`,
  `SUPPORT_API_KEY_<T>`. Non servono nuovi secret né nuove identità.
- Rimosse le env legacy (`JWT_TOKEN_EXCHANGE_ISSUER`, `TOKEN_EXCHANGE_BILLING_*`,
  `SUPPORT_API_ZENDESK_REDIRECT_URI/ORGANIZATION`, `PRODUCT_*`, `WEB_*`, `JWT_TOKEN_PUBLIC_KEY`,
  `USER_REGISTRY_API_KEY`, `USERVICE_USER_REGISTRY_API_KEY`, `SUPPORT_API_KEY`,
  `JWT_TOKEN_EXCHANGE_PRIVATE_KEY/KID`).
- APIM invariato.

### 11. Test

- Unit test nuovi o aggiornati: `DashboardTenantSettingsTest`, `TenantProductCatalogServiceTest`,
  `TenantJwtConfigurationValidatorTest`, `UserRegistryAuthInterceptorTest`, `AzureBlobClientTest`,
  readiness, `ExchangeTokenServiceV2Test`, `SupportServiceImplTest`, `DocumentRestClientConfigTest`.
- `TenantIsolationIntegrationTest`: contesto completo con MockMvc, senza Docker, una chiave diversa per
  tenant. Copre:
  - risorse del tenant corretto;
  - token firmato con la chiave dell'altro tenant: 401;
  - claim diverso dall'header: 400;
  - header mancante: 401;
  - header duplicato: 400.
- `SwaggerConfigTest` si avvia con un registry AR+PNPG (`tenant-test.properties`); `api-docs.json` non
  cambia.
- Cucumber: `application-test.properties` usa un registry AR+PNPG e `CucumberSuite` inietta le chiavi
  dei due tenant. Gli scenari esistenti usano token AR; l'isolamento è coperto dal test MockMvc.

## Rollout e rollback

- `call_release_app.yml` applica immagine e Terraform nella stessa release, quindi nuove env e nuovo
  codice arrivano insieme.
- Non applicare il Terraform con un'immagine precedente: senza `JWT_TOKEN_PUBLIC_KEY` la vecchia
  immagine userebbe la chiave di default di `selc-commons` e risponderebbe 401.
- Rollback: rilasciare insieme immagine **e** Terraform del commit precedente.

## Non fatto (fuori scope o non necessario)

- Tutta la parte Mongo, OneMail, PEC ed Event Hub.
- Bean FreeMarker di `CoreConfig` / `PUBLIC_FILE_STORAGE_BASE_URL`: non usato, lasciato invariato.
- `@ApiFeatureFlag` / `FEATURE_VIEWCONTRACT_ENABLED`: non usato da nessun endpoint.

## Fase successiva: un solo backend

- Un unico Container App con `TENANT_SUPPORTED_TENANTS=AR,PNPG` e registry completo.
- `TENANT_DEFAULT=PNPG` per i token hub-spid-login senza claim.
- `JWT_ISSUER` per tenant (`jwt.issuers`) invece che globale.
- Le API APIM `dashboard` e `imprese/dashboard` puntano allo stesso backend (vedi
  [Ingress_unification.md](./Ingress_unification.md)).
- Gli URL dei servizi a valle puntano alle istanze uniche.
- Configurazione disponibile solo per AR: back-office pagoPA (`PAGO_PA_BACKOFFICE_URL`) e `DOCUMENT_URL`.
