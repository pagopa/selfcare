# institution-ms

> Spring Boot microservice (historically "ms-core") that owns institutions, their onboarded products, delegations between institutions and PEC mail notifications.

| | |
|---|---|
| Path | `apps/institution-ms` |
| Stack | Spring Boot 3.3.0 via `selc-starter-parent` (app POM references `0.3.2-SNAPSHOT`), Java 17, blocking (Spring MVC + Spring Data MongoDB, OpenFeign clients) |
| Type | REST microservice |
| Tenants | Both: separate `-ar` and `-pnpg` deployments, tenant-aware data and storage layer |
| Infra | `infra/resources/institution-ms/` |

## Responsibilities

- Institution registry (`Institution` collection): create from IPA, ANAC, IVASS, Infocamere, PDA or raw data (one `CreateInstitutionStrategy*` per source), update, search, onboarded products, geotaxonomies, billing data.
  - `idSeq` (string, at the root of the institution) is the progressive number of the CRM code, with at least two digits (e.g. `"09"`, `"42"`, `"100"`), as in the CRM codes (`pagopa-psp-09`); the full code (product + institution type + progressive) is built by `contracts-crm-ms`. institution-ms stores it and returns it in `InstitutionResponse` (also on the external APIs), but no API can set it: neither `PUT /institutions/{id}` (`InstitutionPut`, `InstitutionMapperHelper`) nor the creation requests (`InstitutionRequest`). A value stored as a number by older versions is read as its decimal string, without padding (e.g. `7` becomes `"7"`).
  - Automatic assignment, enabled per tenant by `INSTITUTION_ID_SEQ_TENANTS` (comma-separated tenant ids, empty by default, so that a single instance serving several tenants can enable only some of them): `InstitutionConnectorImpl.save`, used by every creation path, gives a new institution (no document with its `_id` yet) the next value of the tenant counter (`InstitutionIdSeqGenerator`), formatted with at least two digits (`%02d`). It never overwrites an `idSeq` and never assigns one to an existing institution. The counter is the document `{ _id: "idSeq", tenantId: "<tenant>", value: <last assigned idSeq, as a number> }` of the `InstitutionCounters` collection (one document per counter), incremented atomically (`findAndModify` + `$inc`): uniqueness comes from the counter, because Cosmos DB cannot add a unique index on `Institution`. The counter is never created by the service: it must be initialized (with `tenantId`, because of the strict data isolation) to the highest existing `idSeq` (compared as a number) before the tenant is added to the list; while it is missing, new institutions are saved without `idSeq` and a warning with the tenant and the institution id is logged. At startup the service logs the enabled tenants, or that the assignment is disabled for every tenant.
- Onboarding bookkeeping on institutions (add/delete onboarded product, `HEAD /onboarding*` checks); on onboarding it upserts a `MailNotification` document consumed by [institution-send-mail-scheduler](institution-send-mail-scheduler.md).
- Delegations between institutions (`Delegations` collection): create, list (v1 and paginated v2), count, delete; notification e-mails to the delegate (SMTP/PEC and OneMail).
  - Types in the model: `PT`, `AOO`, `EA`, `MEMBERSHIP`, `RECIPIENT`. The creation APIs (`POST /delegations`, `POST /delegations/from-taxcode`) accept and return every type (`DelegationCreationTypeResource`, response `DelegationCreationResponse`). The read APIs accept and return only `PT`, `AOO` and `EA` (`DelegationTypeResource`, `DelegationResponse`), and the queries that return delegations always filter on these types (`DelegationType.VISIBLE_TYPES`), so that `MEMBERSHIP` and `RECIPIENT` stay hidden from the current consumers. `GET /delegations/count` is the exception: it counts every type, because the data lake also reads the new types, and it returns only counts per product.
  - Creation rules: an identical `ACTIVE` delegation (same `from`, `to`, product and type) returns 409 (code `0041`). For `MEMBERSHIP` and `RECIPIENT` (`DelegationType.SINGLE_ACTIVE_PER_PRODUCT_TYPES`) the delegator can have only one `ACTIVE` delegation per type and product: if it already has one towards another `to`, the creation returns 409 (code `0048`). The notification e-mail is sent only for `PT` delegations created by `POST /delegations`.
  - Institution types (both creation APIs, checked before the rules above): the product must be in the `products.json` catalogue, otherwise the creation returns 400 (code `0055`). If the product has a `delegationRules` entry for the delegation type (`Product.findDelegationRule`, see [selfcare-onboarding-sdk-product](../libs/selfcare-onboarding-sdk-product.md)), the institution type of the delegator and of the delegate (the `institutionType` of their onboarding on the product, `null` if they have none) must be in `fromInstitutionTypes` and `toInstitutionTypes` respectively, otherwise the creation returns 400 (code `0056`); an absent or empty list does not restrict that side, and a delegation type without a rule is not restricted.
  - The institution `delegation` flag returned by the API is computed when the institution is returned (`InstitutionService.computeDelegationFlag`, one query per response): it is `true` only if the institution is the delegate (`to`) of at least one `ACTIVE` delegation of type `PT`, `AOO` or `EA`. The value stored on the institution is no longer read by the API, but it is still written as before: initialised from the institution creation request, set to `true` when a delegation is created and reset to `false` when a delegation is deleted and the institution is no longer the delegate of any `ACTIVE` delegation (of any type).
  - Creating a delegation by institution IDs or tax codes reactivates a matching deleted record (same sender, recipient, product, and type), retains its ID, and saves the sender and recipient names from the new request.
- Resend `sc-delegations` events from a date (`POST /events/delegations`). The normal event flow is done by [delegation-cdc](delegation-cdc.md); institution changes are published by [institution-cdc](institution-cdc.md).

## Architecture

Multi-module Maven project (`institution-ms` root, package `it.pagopa.selfcare.mscore`):

| Module | Content |
|---|---|
| `app` (`selc-ms-core-app`) | `SelfCareCoreApplication`, `config/application.yml`, `core-config.properties`, `TenantJwtConfigurationValidator`, OpenAPI spec, Cucumber suite |
| `web` | Controllers (`InstitutionController`, `DelegationController`, `DelegationV2Controller`, `OnboardingController`, `ExternalController`, `ManagementController`, `EventsController`), `CoreSecurityConfig`, `SwaggerConfig`, `CustomExceptionHandler`, `LogFilter` |
| `core` | Services (`InstitutionService`, `DelegationService`, `OnboardingService`, `ExternalService`, `MailNotificationService`, `UserNotificationService`, `EventsService`), creation strategies, `MsCoreConfig`, `TenantProductCatalogService` |
| `connector-api` | Connector interfaces and domain model |
| `connector/dao` | Mongo entities `InstitutionEntity`, `DelegationEntity`, `MailNotificationEntity`, repositories, `MongoCustomConnectorImpl`, `TenantOwnershipPolicy`, `TenantAwareEntityWriter`, `MongoReadinessIndicator` |
| `connector/rest` | Feign clients: party-registry-proxy, PDV User Registry, [user-ms](user-ms.md), OneMail, Event Hub; `TenantHeaderInterceptor` |
| `connector/email` | SMTP sender (`EmailConnectorImpl`) |
| `connector/azure-storage` | `AzureBlobClient` (mail templates) |

Shared libraries: [selfcare-commons](../libs/selfcare-commons.md) (`selc-commons-base`, `-web`, `-tenant`, `-connector-rest`, ...), [selfcare-onboarding-sdk-product](../libs/selfcare-onboarding-sdk-product.md), [selfcare-sdk-health-spring](../libs/selfcare-sdk-health-spring.md), [selfcare-cucumber-sdk](../libs/selfcare-cucumber-sdk.md).

## API

Spec: `apps/institution-ms/app/src/main/docs/openapi.json` (title `institution-ms`, generated by `SwaggerConfigTest` in `app`). All endpoints require a bearer JWT.

| Area | Main endpoints | APIM tags |
|---|---|---|
| Institutions | `GET/POST /institutions`, `GET/PUT /institutions/{id}`, `POST /institutions/from-{ipa,anac,ivass,infocamere,pda}`, `POST /institutions/pg`, `POST /institutions/insert/{externalId}`, `GET /institutions/{institutionId}/onboardings`, `GET /institutions/{id}/products`, `DELETE /institutions/{id}/products/{productId}`, `PUT /institutions/{institutionId}/created-at` | `external-v2`, `external-pnpg`, `internal-v1`, `support`, `support-pnpg` on reads/updates |
| Delegations | `GET/POST /delegations`, `POST /delegations/from-taxcode`, `GET /delegations/{delegators,delegates}/{institutionId}`, `GET /delegations/count`, `DELETE /delegations/{delegationId}`, `GET /v2/delegations[/delegations-with-pagination]` | `external-v2`, `internal-v1`, `support` |
| Onboarding | `HEAD /onboarding`, `HEAD /onboarding/verify`, `HEAD /onboarding/institution/{externalId}/products/{productId}` | — |
| External (legacy) | `GET /external/institutions[/{externalId}[/products[/{productId}/billing]\|/geotaxonomies]]` | — |
| Management / events | `POST /bulk/institutions`, `POST /events/delegations` | — |

Not an application API in APIM. It is a backend of external APIs in `infra/resources/_modules/apim_external_api/`: `external` v2, `external/support`, `external/internal`, `external/notification-event` (`apim.tf`); `external/pn-pg`, `external/data-vault`, `external/pn-pg/support` (`apim_pnpg.tf`); `external/test/v1` (`apim_delegations_test.tf`).

## Data and messaging

| Resource | Usage |
|---|---|
| MongoDB `selcMsCore`: `Institution`, `Delegations`, `MailNotification`, `InstitutionCounters` | Read/write; all four carry an internal `tenantId` |
| Event Hub `sc-delegations` | Resend of delegation events only (`EventsServiceImpl`) |
| Blob storage, binding `products` | `products.json` catalogue (via tenant registry) |
| Blob storage, binding `mail-templates` (documents container) | Mail templates, e.g. `contracts/template/mail/delegation-notification/1.0.1.json` |
| SMTP (Aruba PEC) / OneMail | Delegation notifications to institutions / users |

Change streams: `Institution` → [institution-cdc](institution-cdc.md); `Delegations` → [delegation-cdc](delegation-cdc.md).

## Integrations

| Client (spec copy) | Used for |
|---|---|
| [registry-proxy](registry-proxy.md) (`connector/rest/docs/openapi/registry_proxy.json`) | IPA/ANAC/IVASS/Infocamere/PDA lookups |
| PDV User Registry (`user_registry.json`) | User personal data |
| [user-ms](user-ms.md) (`selfcare-user-docs.json`) | Institution users and e-mails |
| OneMail (`one_mail.json`) | Delegation e-mails to users (`USER_MAIL_ENABLED`) |

Callers keep committed copies of this spec: `apps/dashboard-bff/docs/openapi/api-selfcare-core-docs.json`, `apps/external-api/src/main/docs/openapi/api-selfcare-core-docs.json`, `apps/onboarding-bff/connector/rest/docs/openapi/api-selfcare-core-docs.json`, `apps/onboarding-ms/src/main/openapi/core.json`, `apps/onboarding-functions/src/main/openapi/core.json`, `apps/iam/src/main/openapi/institution_openapi.json`.

## Configuration

Properties live in `app/src/main/resources/config/` and in each connector's `src/main/resources/config/*.properties`. Main env vars:

| Group | Env vars |
|---|---|
| Server | `APP_SERVER_PORT`, `APP_LOG_LEVEL`, `MONGO_TEMPLATE_LOG_LEVEL` (`DEBUG` by default, logs every query), `MAX_PAGE_SIZE` |
| Tenant registry | `SELFCARE_TENANT_DATA_ISOLATION`, `TENANT_SUPPORTED_TENANTS`, `TENANT_DEFAULT`, `TENANT_MONGODB_ENABLED`, `TENANT_STORAGE_ENABLED`, `TENANT_STORAGE_MANDATORY_KEYS`, `TENANT_STRICT_DATA_ISOLATION`, `MONGODB_APPNAME` |
| MongoDB / JWT (referenced by the registry) | `MONGODB_CONNECTION_STRING_<TENANT>`, `JWT_PUBLIC_KEY_<TENANT>`; legacy single-tenant `MONGODB_CONNECTION_URI`, `MONGODB_NAME_SELC_MSCORE` |
| Storage identities | `INSTITUTION_PRODUCTS_STORAGE_CLIENT_ID`, `INSTITUTION_MAIL_TEMPLATES_STORAGE_CLIENT_ID` |
| Institutions | `INSTITUTION_ID_SEQ_TENANTS` (tenants with automatic `idSeq` assignment, e.g. `AR`; empty by default) |
| REST clients | `USERVICE_PARTY_REGISTRY_PROXY_URL`, `USERVICE_USER_REGISTRY_URL`, `USER_REGISTRY_API_KEY`, `SELFCARE_USER_URL`, `ONE_MAIL_URL`, `ONE_MAIL_API_KEY`, `ONE_MAIL_SENDER_ADDRESS` |
| Event Hub | `EVENT_HUB_BASE_PATH`, `EVENT_HUB_SC_DELEGATIONS_TOPIC`, `SHARED_ACCESS_KEY_NAME`, `EVENTHUB_SENDER_MANAGED_IDENTITY_CLIENT_ID` |
| Mail | `SMTP_HOST`, `SMTP_PORT`, `SMTP_SSL`, `SMTP_USR`, `SMTP_PSW`, `MAIL_SENDER_ADDRESS`, `DESTINATION_MAILS`, `SEND_DELEGATION_PEC`, `USER_MAIL_ENABLED`, `PEC_NOTIFICATION_DISABLED`, `PEC_NOTIFICATION_DISABLED_TENANTS` (comma-separated tenants with PEC notifications disabled), `PEC_NOTIFICATION_FREQUENCY`, `EPOCH_DATE_PEC_NOTIFICATION`, `MAIL_TEMPLATE_DELEGATION_NOTIFICATION_PATH`, `ONBOARDING_SEND_EMAIL_TO_INSTITUTION`, `ONBOARDING_INSTITUTION_ALTERNATIVE_EMAIL`, `LOGO_URL`, `LOGO_URL_PNPG` (PNPG override of `LOGO_URL`), `PAGOPA_LOGO_URL` |

The [app README](../../apps/institution-ms/README.md) documents the registry JSON shape, the storage bindings and the rollout/rollback procedure.

## Multitenancy

- **Tenant resolution**: `X-Tenant-Id` is read by the `selc-commons-web` JWT filter (duplicated or missing headers are rejected), the JWT is verified with that tenant's key and the tenant is stored in `TenantContext`; `TenantJwtConfigurationValidator` fails startup if a supported tenant has no JWT key. The header is logged (`LogFilter`) and forwarded to Feign clients (`TenantHeaderInterceptor`).
- **Resource selection**: MongoDB connection/database, JWT key and the `products` / `mail-templates` blob bindings come from `SELFCARE_TENANT_DATA_ISOLATION` (`TenantProductCatalogService` loads one product catalogue per tenant). Each Terraform stack registers only its own tenant (`AR` or `PNPG`).
- **Data isolation**: `TenantOwnershipPolicy` adds the `tenantId` criterion to queries (including aggregation joins), `TenantAwareEntityWriter` stamps `tenantId` on writes and rejects ownership conflicts. All six stacks currently set `TENANT_STRICT_DATA_ISOLATION=false` (compatibility mode: untagged legacy documents are still visible); the code default is `true`.
- **Readiness**: `mongoReadiness` pings the database of every supported tenant.

### OpenSpec change: `institution-ms-multitenant-database-layer`

Spec-driven change stored in `apps/institution-ms/openspec/` (not archived yet; all tasks marked done):

- [Proposal](../../apps/institution-ms/openspec/changes/institution-ms-multitenant-database-layer/proposal.md): adopt the `user-group-ms` model (shared tenant resolution, registry-based Mongo routing, persisted `tenantId`, scoped queries) for `Institution`, `Delegations` and `MailNotification`; strict mode is breaking for untagged data, so backfill or a compatibility window is needed.
- [Design](../../apps/institution-ms/openspec/changes/institution-ms-multitenant-database-layer/design.md): reuse the commons tenancy graph, keep the custom Mongo converter, centralize ownership predicates at the DAO boundary, scope aggregation roots and joins separately, tenant-complete readiness, Terraform wiring and migration plan.
- [Tasks](../../apps/institution-ms/openspec/changes/institution-ms-multitenant-database-layer/tasks.md): 8 groups (shared integration, ownership policy, institution, delegation, mail notification, readiness, acceptance tests, Terraform).
- [Spec delta `institution-tenant-persistence`](../../apps/institution-ms/openspec/changes/institution-ms-multitenant-database-layer/specs/institution-tenant-persistence/spec.md): requirements and scenarios for tenant scope, registry bindings, startup validation, ownership, query/aggregation isolation, legacy compatibility and readiness.

The proposal lists tenant-aware Azure Storage as out of scope; the current code and Terraform nevertheless already route product and mail-template storage through the tenant registry (README section "Tenant-aware blob storage").

Related platform docs: [../multitenancy.md](../multitenancy.md), [Step 2 architecture](../specs/MULTITENANT/Step_2/ARCHITECTURE.md), [Database identification](../specs/MULTITENANT/Step_2/Database_identification.md), [Storage identification](../specs/MULTITENANT/Step_2/Storage_identification.md), [JWT key resolution](../specs/MULTITENANT/Step_2/JWT_Key_Resolution.md).

## Build, run and test

```bash
mvn -f apps/institution-ms/pom.xml clean package
mvn -f apps/institution-ms/pom.xml test
cd apps/institution-ms && mvn spring-boot:run -pl app
# regenerate app/src/main/docs/openapi.json
cd apps/institution-ms && mvn test -pl app -am -Dtest=SwaggerConfigTest -Dsurefire.failIfNoSpecifiedTests=false
# Cucumber integration tests (Docker required), as in CI: run from apps/institution-ms
mvn test -Dtest=it.pagopa.selfcare.mscore.integration_test.CucumberSuite -Dsurefire.failIfNoSpecifiedTests=false
mvn --projects :test-coverage --also-make verify -Pinstitution-ms,report
```

Cucumber features in `app/src/test/resources/features/` (institution, delegation, delegationV2, onboarding, external, management, tenant-isolation). The runner starts `apps/institution-ms/docker-compose.yml` (MongoDB, Azurite, Azure CLI, MockServer, a `userms` container).
Compose starts `userms` only after the Azurite seeder exits successfully, so its AR product catalog is available at startup.

## Deployment

- Container Apps `selc-<env>-institution-ms` (AR) and `selc-<env>-pnpg-institution-ms` (PNPG), image `selfcare-institution-ms`, stacks `dev|uat|prod-ar` and `dev|uat|prod-pnpg`; the stacks also provision database `selcMsCore` and collections `Institution`, `Delegations`, `MailNotification`, `InstitutionCounters`.
- PR: `.github/workflows/pr_institution_ms.yml`, `.github/workflows/pr_institution_ms_infra.yml`; integration tests: `.github/workflows/integration_test_institution_ms.yml`.
- Release: `.github/workflows/trigger_release_institution_ms.yml` → `release_app.yml` for `ar` and `pnpg`; DEV auto-release via `trigger_deploy_after_merge.yml`.

## References

- [App README](../../apps/institution-ms/README.md)
- [institution-cdc](institution-cdc.md), [delegation-cdc](delegation-cdc.md), [institution-send-mail-scheduler](institution-send-mail-scheduler.md), [user-group-ms](user-group-ms.md)
- [Architecture](../architecture.md), [Testing](../testing.md), [CI/CD](../ci-cd.md), [Specs](../specs/README.md)
