# dashboard-bff

> Spring Boot backend-for-frontend of the SelfCare dashboard (Area Riservata and PNPG "imprese"): institution, user, group, product, delegation, document and token-exchange APIs for the logged-in user.

| | |
|---|---|
| Path | `apps/dashboard-bff` |
| Stack | Spring Boot (parent `selc-starter-parent` 0.3.2-SNAPSHOT), Java 17, blocking (Spring MVC + OpenFeign) |
| Type | BFF |
| Tenants | Both: separate `-ar` and `-pnpg` deployments (AR under `dashboard`, PNPG under `imprese/dashboard`), tenant-aware JWT, storage, PDV, token exchange and support settings |
| Infra | `infra/resources/dashboard-bff/` |

## Responsibilities

- Serve the dashboard front-end: institution details and updates (logo, geographic taxonomies), onboarded products, partners and delegations.
- User management on an institution: list, search, add, update, suspend/activate/delete users and product roles; user groups CRUD and membership.
- Product information (roles, brokers, back-office URL) from the product catalogue (`products.json` on blob storage).
- Token exchange: mint short-lived JWTs to enter product back-offices, the admin back-office and the billing portal (`/v2/token/exchange*`).
- Documents/contracts download and Zendesk support requests.
- Fine-grained authorization on every endpoint through IAM permissions and user/group membership.

## Architecture

Single Maven module, package `it.pagopa.selfcare.dashboard` (`apps/dashboard-bff/src/main/java`):

| Package | Content |
|---|---|
| `controller` | `InstitutionController`, `InstitutionV2Controller`, `UserV2Controller`, `UserGroupV2Controller`, `ProductController`, `ProductV2Controller`, `DelegationController`, `DocumentController`, `SupportController`, `TokenV2Controller` |
| `service` | Interface + `Impl` per domain (`InstitutionService`, `InstitutionV2Service`, `UserV2Service`, `UserGroupV2Service`, `ProductService`, `DelegationService`, `DocumentService`, `BrokerService`, `SupportService`, `FileStorageService`) |
| `client` | Feign clients (core, onboarding, user, user group, IAM, document, pagoPA back-office, user registry, `azure_storage`) |
| `security` | `SelfCarePermissionEvaluatorV2`, `ExchangeTokenServiceV2`, `FilterAuthorityDomain` |
| `interceptor` | `UserRegistryAuthInterceptor` (per-tenant PDV key), `BackOfficeAuthorizationInterceptor` |
| `tenant` | `DashboardTenantSettings` / `DashboardTenantDefinition`: per-tenant `tokenExchange` and `support` sections of the registry |
| `config` | Security, method security, Feign, Swagger, exchange-token configuration; `DashboardTenantConfig`, `TenantJwtConfigurationValidator`, `TenantProductCatalogService` |
| `aspect` | `@ApiFeatureFlag` (endpoints enabled by property, e.g. `feature.viewcontract.enabled`) |
| `health` | `ProductBlobStorageReadinessIndicator`, `InstitutionLogoBlobStorageReadinessIndicator` |

Main dependencies (`apps/dashboard-bff/pom.xml`): `selc-commons-base`, `selc-commons-web`, `selc-commons-connector-rest`, `selc-commons-tenant` 2.25.0; [selfcare-onboarding-sdk-common](../libs/selfcare-onboarding-sdk-common.md) and [selfcare-onboarding-sdk-product](../libs/selfcare-onboarding-sdk-product.md) 0.18.2; [selfcare-sdk-health-spring](../libs/selfcare-sdk-health-spring.md) 0.1.0; `azure-identity`, `azure-storage-blob`.

```mermaid
flowchart LR
  FE[Dashboard front-end] --> APIM[APIM dashboard / imprese/dashboard]
  APIM --> BFF[dashboard-bff]
  BFF --> CORE[institution-ms]
  BFF --> USR[user-ms]
  BFF --> GRP[user-group-ms]
  BFF --> ONB[onboarding-ms]
  BFF --> IAM[iam]
  BFF --> DOC[document-ms]
  BFF --> BO[pagoPA back-office]
  BFF --> PDV[PDV User Registry]
  BFF --> BLOB[(Blob: products.json, logos)]
```

## API

Application API published through `infra/resources/_modules/apim_api` (module `apim_api_bff_dashboard`): AR `selc-<env>-api-bff-dashboard` ("BFF Dashboard API", base path `dashboard`), PNPG `selc-<env>-pnpg-api-bff-dashboard` ("BFF PNPG Dashboard API", base path `imprese/dashboard`); `tenant_enforcement_enabled = true`, `jwt_tenant_resolution_enabled = false`.

| Base path | Main operations |
|---|---|
| `/v1/institutions` | `GET /{institutionId}`, `PUT /{institutionId}`, `PUT /{institutionId}/logo`, `PUT /{institutionId}/geographic-taxonomy`, `GET /products`, `/{institutionId}/partners`, `/{institutionId}/institutions` |
| `/v2/institutions` | Institution list and details, users per institution/product (list, add, update, count), contract and onboardings info, pending onboardings, contract update |
| `/v2/users` | `GET /{id}`, `PUT /{id}`, `POST /search`, suspend/activate/delete, users by institution, `/otp-info` |
| `/v2/user-groups` | Create, update, delete, activate/suspend, members add/remove, `/me` |
| `/v1/products`, `/v2/products` | Product roles, brokers by institution type, `my-permissions`, back-office URL |
| `/v1/delegations` | Create delegation |
| `/v1/documents` | `/status`, institution/product documents and download |
| `/v1/support` | Zendesk support request |
| `/v2/token` | `exchange`, `exchange/back-office/admin`, `exchange/fatturazione` |

Spec: `apps/dashboard-bff/src/main/resources/swagger/api-docs.json`, generated by `SwaggerConfigTest` from `/v3/api-docs` and used as APIM `openapi_path` (descriptions in `swagger_en.properties` / `swagger_it.properties`).

## Data and messaging

- No own database, topic or queue.
- Blob storage, selected per tenant by the registry: storage key `products` (catalogue `products.json`) and `institution-logos` (web storage, container `$web`), accessed with managed identity or connection strings.

## Integrations

Feign clients (`client/`) and the committed spec copies in `apps/dashboard-bff/docs/openapi/` used by the OpenAPI generator (`pom.xml`):

| Spec copy | Clients | Target (env var) |
|---|---|---|
| `api-selfcare-core-docs.json` | `CoreInstitutionApiRestClient`, `CoreDelegationApiRestClient`, `CoreOnboardingApiRestClient`, `CoreManagementApiRestClient` | [institution-ms](institution-ms.md) (`MS_CORE_URL`) |
| `selfcare-onboarding-openapi.json` | `OnboardingRestClient` | [onboarding-ms](onboarding-ms.md) (`ONBOARDING_URL`) |
| `selfcare-user-docs.json` | `UserApiRestClient`, `UserInstitutionApiRestClient`, `UserPermissionRestClient` | [user-ms](user-ms.md) (`SELFCARE_USER_URL`) |
| `user-group-docs.json` | `UserGroupRestClient` | [user-group-ms](user-group-ms.md) (`MS_USER_GROUP_URL`) |
| `api-iam-docs.json` | `IamRestClient`, `IamExternalRestClient` | [iam](iam.md) (`IAM_URL`) |
| `api-document-docs.json` | `DocumentRestClient`, `DocumentContentRestClient` | [document-ms](document-ms.md) (`DOCUMENT_URL`) |
| `api-selfcare-backoffice-docs.json` | `MsBackOfficeChannelApiClient`, `MsBackOfficeStationApiClient` | pagoPA back-office (`PAGO_PA_BACKOFFICE_URL`, `BACKOFFICE_PAGO_PA_API_KEY`) |
| (none) | `UserRegistryRestClient` | PDV User Registry (`USERVICE_USER_REGISTRY_URL`; API key per tenant from the registry `userRegistry.apiKeyEnvVar`) |

## Configuration

From `apps/dashboard-bff/src/main/resources/config/*` and `infra/resources/dashboard-bff/*`:

| Group | Variables |
|---|---|
| Server / logging | `B4F_DASHBOARD_SERVER_PORT`, `B4F_DASHBOARD_LOG_LEVEL`, `B4F_DASHBOARD_SECURITY_CONNECTOR`, `MULTIPART_MAX_FILE_SIZE` |
| Tenant registry | `TENANT_SUPPORTED_TENANTS` (default `AR`), `TENANT_DEFAULT` (tenant of claim-less SPID tokens), `TENANT_STORAGE_MANDATORY_KEYS` (default `products,institution-logos`), `SELFCARE_TENANT_DATA_ISOLATION` (registry JSON, see [Multitenancy](#multitenancy)) |
| Referenced by the registry (per tenant `<T>`) | `JWT_PUBLIC_KEY_<T>`, `USER_REGISTRY_API_KEY_<T>`, `JWT_TOKEN_EXCHANGE_PRIVATE_KEY_<T>`, `JWT_TOKEN_EXCHANGE_KID_<T>`, `SUPPORT_API_KEY_<T>`, `PRODUCTS_STORAGE_CLIENT_ID_<T>`, `INSTITUTION_LOGOS_STORAGE_CLIENT_ID_<T>` |
| Security | `JWT_ISSUER` (PNPG stacks: `SPID`) |
| Token exchange | `JWT_TOKEN_EXCHANGE_DURATION` (issuer, key, kid and billing URL/audience are per tenant) |
| Clients | URLs and keys in [Integrations](#integrations); `REST_CLIENT_*`, `IAM_REST_CLIENT_*`, `SELFCARE_USER_REST_CLIENT_*`, `USERVICE_MS_CORE_REST_CLIENT_*`, `PAGO_PA_BACKOFFICE_REST_CLIENT_*` timeouts and logger levels |
| Storage | `PUBLIC_FILE_STORAGE_BASE_URL`, `INSTITUTION_LOGO_ALLOWED_EXTENSIONS`, `INSTITUTION_LOGO_ALLOWED_MIME_TYPES` (accounts and containers are per tenant) |
| Support / features | `SUPPORT_API_ZENDESK_ACTION_URI`, `FEATURE_VIEWCONTRACT_ENABLED`, `USER_STATES_FILTER`, `DOCUMENTS_ALLOWED_ATTACHMENTS` (Zendesk key, redirect URI and organization are per tenant) |

Secrets injected by Terraform from Key Vault: `APPLICATIONINSIGHTS_CONNECTION_STRING`, `BACKOFFICE_PAGO_PA_API_KEY` (AR), `JWT_PUBLIC_KEY_<T>`, `USER_REGISTRY_API_KEY_<T>`, `JWT_TOKEN_EXCHANGE_PRIVATE_KEY_<T>`, `JWT_TOKEN_EXCHANGE_KID_<T>`, `SUPPORT_API_KEY_<T>`. Application Insights role name `b4f-dashboard`.

## Multitenancy

- **Tenant resolution**: APIM sets `X-Tenant-Id` from the host (`jwt_tenant_resolution_enabled = false`). The `selc-commons-web` JWT filter rejects a duplicated header or a header that does not match the token `tenant_id` claim (400), verifies the token with the key of that tenant (401 otherwise) and stores the tenant in `TenantContext`. Claim-less SPID tokens get `TENANT_DEFAULT`. `TenantJwtConfigurationValidator` fails startup if a supported tenant has no JWT key.
- **Registry**: `config/tenant-config.properties` loads `SELFCARE_TENANT_DATA_ISOLATION` through `selc-commons-tenant` (`DashboardTenantConfig`), with `tenant.mongodb.required=false` because the BFF has no database. Each tenant entry declares `jwt`, `userRegistry`, `storages.products`, `storages.institution-logos` and two dashboard sections, `tokenExchange { issuer, privateKeyEnvVar, kidEnvVar, billingUrl, billingAudience }` and `support { apiKeyEnvVar, redirectUri, organization }`, parsed and validated at startup by `tenant/DashboardTenantSettings`. Secrets are referenced by environment variable name.
- **Resource selection**: `TenantProductCatalogService` keeps one in-memory product catalogue per tenant and refreshes it directly from Blob Storage without temporary files. `AzureBlobClient` uploads logos to the tenant `institution-logos` storage, `UserRegistryAuthInterceptor` sets the tenant PDV key, `ExchangeTokenServiceV2` signs with the tenant key/kid/issuer and passes the tenant to IAM, `SupportServiceImpl` uses the tenant Zendesk settings. Readiness probes every supported tenant.
- **Downstream**: internal Feign clients forward the validated tenant as `X-Tenant-Id` through `AuthorizationHeaderInterceptor` (`selc-commons-connector-rest`), which fails if the tenant is missing. PDV and the pagoPA back-office do not receive it.
- One deployment per tenant (`selc-<env>-dashboard-backend`, `selc-<env>-pnpg-dashboard-backend`); each Terraform stack registers only its own tenant.

See [multitenancy](../multitenancy.md), the [implementation checklist](../specs/MULTITENANT/Step_2/DashboardBff_implementation.md) and [MULTITENANT Step 2 ingress unification](../specs/MULTITENANT/Step_2/Ingress_unification.md).

## Build, run and test

```bash
mvn -f apps/dashboard-bff/pom.xml clean package     # build (generates clients from docs/openapi/)
mvn -f apps/dashboard-bff/pom.xml test              # unit tests
# regenerate src/main/resources/swagger/api-docs.json
mvn -f apps/dashboard-bff/pom.xml test -Dtest=SwaggerConfigTest -Dsurefire.failIfNoSpecifiedTests=false
# Cucumber (needs Docker; from the repo root)
mvn -f apps/dashboard-bff/pom.xml test -Dtest=it.pagopa.selfcare.dashboard.integration_test.CucumberSuite
```

- Cucumber runner `it.pagopa.selfcare.dashboard.integration_test.CucumberSuite`; features `Delegation`, `Document`, `Institution`, `Product`, `Support`, `Token`, `User`, `UserGroup` in `src/test/resources/features/`; the runner starts `apps/dashboard-bff/docker-compose.yml` via Testcontainers (supporting files in `integration-test-config/`). The test registry (`application-test.properties`) declares AR and PNPG; `CucumberSuite` injects the JWT and token-exchange keys of both tenants.
- `TenantIsolationIntegrationTest` (full context, MockMvc, no Docker) signs tokens with a different key per tenant and checks key isolation, header/claim mismatch (400), missing tenant (401) and per-tenant settings; `SwaggerConfigTest` also boots with an AR+PNPG registry (`src/test/resources/tenant-test.properties`).
- Unit tests that install mock authentication must clear the Spring Security context in teardown so the MockMvc tenant tests do not inherit it.
- The institution-ms test environment (`src/test/resources/institutionenv`) supplies dummy AR credentials for User Registry, OneMail and PEC, required by tenant registry validation at startup.
- `InstitutionV2ControllerSecurityTest` loads the production `MethodSecurityConfig` and permission evaluator to verify managed-institution access with and without a product filter. Unlike standalone MockMvc controller tests, it enforces `@PreAuthorize`: only `Selc:ViewManagedInstitutions` grants access; `Selc:ViewDelegations` alone does not.
- CI: `.github/workflows/integration_tests_dashboard_bff.yml`. See [testing](../testing.md).

## Deployment

- Container App `selc-<env>-dashboard-backend` (PNPG `selc-<env>-pnpg-dashboard-backend`), image `selfcare-dashboard-backend`; stacks `infra/resources/dashboard-bff/{dev,uat,prod}-{ar,pnpg}`.
- PR checks: `pr_dashboard_bff.yml` (`call_code_review.yml`), `pr_dashboard_bff_infra.yml` (`pagopa/dx` `infra_plan.yaml` on `infra/resources/dashboard-bff`).
- Release: `trigger_release_dashboard_bff.yml` calls `release_app.yml` (app `dashboard-bff`) for AR and PNPG, then updates the GitHub variable for domain `dashboard-bff`.
- See [CI/CD](../ci-cd.md) and [infrastructure](../infrastructure.md).

## References

- No `README.md` in `apps/dashboard-bff`; see [architecture](../architecture.md) and [selfcare-starter-parent](../libs/selfcare-starter-parent.md).
- [user-ms](user-ms.md), [user-group-ms](user-group-ms.md), [institution-ms](institution-ms.md), [iam](iam.md), [onboarding-ms](onboarding-ms.md)
- [MULTITENANT specs](../specs/MULTITENANT/DESIGN_REVIEW.md), [multitenancy](../multitenancy.md), [specs index](../specs/README.md)
