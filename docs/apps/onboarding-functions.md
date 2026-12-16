# onboarding-functions

> Azure Function App (Quarkus + Durable Functions) that runs the asynchronous onboarding workflows: contracts, tokens, e-mails, institution/user/delegation creation, notifications to downstream consumers and housekeeping.

| | |
|---|---|
| Path | `apps/onboarding-functions` |
| Stack | Quarkus 3.5.1 (`quarkus-azure-functions`), Java 17, Azure Functions Java library + Durable Task (`durabletask-azure-functions` 1.4.0), blocking |
| Type | Azure Functions |
| Tenants | Both: one Function App per tenant (`selc-<env>-onboarding-fn`, `selc-<env>-pnpg-onboarding-fn`) |
| Infra | `infra/resources/onboarding-functions/` |

## Responsibilities

- Run the `Onboardings` orchestration for each onboarding state change requested by [onboarding-ms](onboarding-ms.md), choosing a workflow by `workflowType`.
- Build contracts and attachments, save tokens, apply the PagoPA signature, send registration/approval/completion/rejection e-mails.
- Create institutions, onboardings, users and delegations on [institution-ms](institution-ms.md) and [user-ms](user-ms.md); handle aggregator onboardings in batches.
- Publish onboarding notifications (called by [onboarding-cdc](onboarding-cdc.md)) to Event Hub topics and to the [webhook](webhook.md) service; resend and count notifications.
- Delete institutions/users, reject pending contract updates, send contract-update campaign mails, purge Durable Task history.

## Architecture

Package `it.pagopa.selfcare.onboarding` (`apps/onboarding-functions/src/main/java`): `functions/` (function entry points), `workflow/` (one `WorkflowExecutor` per workflow type), `service/` (business logic, `HttpFunctionGuard`, `HttpJwtValidator`), `client/` (event hub, webhook, external REST clients), `config/`, `storage/` (`ContractBlobClientProvider`), `context/TenantContext`. Shared libraries: [selfcare-onboarding-sdk-common](../libs/selfcare-onboarding-sdk-common.md), [selfcare-onboarding-sdk-crypto](../libs/selfcare-onboarding-sdk-crypto.md), [selfcare-onboarding-sdk-azure-storage](../libs/selfcare-onboarding-sdk-azure-storage.md) (0.18.1). Host settings in `host.json` (`functionTimeout` 1 minute, Durable hub `JavaTestHub`, `maxConcurrentActivityFunctions` 10).

### Triggers

| Function | Trigger | Purpose |
|---|---|---|
| `StartOnboardingOrchestration` | HTTP GET/POST `?onboardingId=` | Schedules the `Onboardings` orchestration (input: onboarding id + tenant) |
| `TriggerBuildAttachmentsAndSaveTokens` | HTTP POST | Schedules `BuildAttachmentAndSaveTokens` |
| `Notification` | HTTP POST `?queueEvent=ADD\|UPDATE` | Sends the onboarding notification (called by onboarding-cdc) |
| `ResendNotification`, `ResendNotifications`, `CountNotifications` | HTTP POST / POST / GET `onboardings/notifications/count` | Resend one/many notifications (`NotificationsSender` orchestration), count them |
| `TriggerDeleteInstitutionAndUser` | HTTP GET | Schedules `DeleteInstitutionAndUserOnboarding` |
| `SendContractUpdateMail` | HTTP POST | Contract update campaign e-mails |
| `CheckOrganization`, `TestToken`, `messageAcknowledgment`, `webhookTest`, `TestSendEmail` | HTTP HEAD / GET / POST `acknowledgment/{productId}/message/{messageId}/status/{status}` / POST / POST | External (FD) checks, acknowledgments and diagnostics |
| `PurgeInstancesCompleted`, `PurgeInstancesAll` | Timer `0 0 11 * * *`, `0 0 12 * * *` | Purge Durable Task instances (`onboarding-functions.purge.*` windows) |

All HTTP triggers use `authLevel = FUNCTION` and pass through `HttpFunctionGuard.authorize`: function key, `X-Tenant-Id` header (missing/unsupported tenant: 400) and an RS256 JWT verified by `HttpJwtValidator` (invalid: 401).

Auth service tokens additionally require `iss=PAGOPA`, explicit matching `tenant_id`
and the audience configured for that tenant. The function-name allowlist defaults to
`Notification`: violations are logged, or return `403` with `SERVICE_TOKEN_ENFORCE=true`.
In enforcement mode `Notification` requires a service token, with a temporary SPID
exception controlled by `JWT_LEGACY_SERVICE_TOKEN_ENABLED` (default `true`) for the
unmigrated CDC. Other triggers retain legacy nonservice-token behavior.

### Orchestrations

| Orchestrator | Started by | What it does |
|---|---|---|
| `Onboardings` | `StartOnboardingOrchestration` | Loads the onboarding in the tenant scope, picks a `WorkflowExecutor` and runs the step for the current status (`REQUEST`, `TOBEVALIDATED`, `PENDING`, `PENDING_IN_REVIEW`, `REJECTED`), then updates the status. Skips "phantom approvals" (`TOBEVALIDATED` without approver) |
| `OnboardingsAggregate` / `OnboardingsAggregateBatch` | Sub-orchestrations of aggregator workflows | Create aggregate onboardings in batches (`AGGREGATE_BATCH_SIZE`, `MAX_BATCHES_BEFORE_CONTINUE`, `continueAsNew`) |
| `BuildAttachmentAndSaveTokens` | `TriggerBuildAttachmentsAndSaveTokens` | Build attachments and save their tokens |
| `NotificationsSender` | `ResendNotifications` | Page through notifications to resend |
| `DeleteInstitutionAndUserOnboarding` | `TriggerDeleteInstitutionAndUser` | Delete institution and user onboardings, reject pending contract updates |

Workflow types mapped in `functions/OnboardingFunctions.java` to `workflow/WorkflowExecutor*`: `CONTRACT_REGISTRATION`, `CONTRACT_REGISTRATION_AGGREGATOR`, `CONTRACT_WITH_COUNTERSIGNATURE`, `FOR_APPROVE`, `FOR_APPROVE_PT`, `FOR_APPROVE_GPU`, `CONFIRMATION`, `CONFIRMATION_AGGREGATE`, `CONFIRMATION_AGGREGATOR`, `IMPORT`, `IMPORT_AGGREGATION`, `USERS`, `USERS_PG`, `USERS_EA`, `INCREMENT_REGISTRATION_AGGREGATOR`, `CONTRACT_UPDATE`. Activities (names in `functions/utils/ActivityName.java`) include build contract/attachment, save token, send mail (registration, approve, completion, rejection, delete), create institution/onboarding/users/delegation, store `activatedAt`, reject outdated and override pending onboardings, sync product users, activate contract, aggregates CSV and token/attachment deletion. Retries use `RETRY_MAX_ATTEMPTS`, `FIRST_RETRY_INTERVAL`, `BACKOFF_COEFFICIENT`.

```mermaid
sequenceDiagram
  participant MS as onboarding-ms
  participant FN as onboarding-functions
  participant DB as Mongo selcOnboarding
  participant CDC as onboarding-cdc
  MS->>FN: StartOnboardingOrchestration (key + X-Tenant-Id + JWT)
  FN->>DB: read onboarding, run WorkflowExecutor activities
  FN->>DB: update status (e.g. COMPLETED)
  DB-->>CDC: change stream
  CDC->>FN: Notification?queueEvent=ADD|UPDATE
  FN-->>FN: Event Hub topics + webhook
```

## API

Base path `/api/<FunctionName>` on the Function App. Specs in `apps/onboarding-functions/src/main/openapi/`: `openapi.json` (own spec) and `openapi-apim-function.json` (operations published through APIM: `ResendNotification`, `onboardings/notifications/count`, tag `support`). APIM external API modules `apim_external_api_ms_v2`, `apim_selfcare_support_service_v1` and `apim_external_api_contract_public_v1` use `BACKEND_BASE_URL = https://selc-<env>-onboarding-fn.azurewebsites.net` (`infra/resources/_modules/apim_external_api/apim.tf`).

## Data and messaging

- MongoDB database `selcOnboarding` of the execution tenant: onboardings and tokens shared with onboarding-ms. The Mongo client and database are resolved per tenant from `TENANT_REGISTRY_JSON` `mongo` (`MONGODB_CONNECTION_STRING_<T>`, `config/TenantMongoClientProducer` + `TenantMongoDatabaseResolver`); Panache access outside a tenant scope fails. `MONGODB_CONNECTION_URI` is still required by the Quarkus extension but not used.
- Contract storage per tenant (`storages.contracts` of the tenant registry, `storage/ContractBlobClientProvider`); tenant filter on queries per `SELFCARE_TENANT_STRICT_DATA_ISOLATION` (`context/TenantDataIsolation`); product configuration from the product storage account.
- Notifications: Event Hub REST (`EVENT_HUB_BASE_PATH`, `{hubName}/messages`) to consumers `standard` (`STANDARD_TOPIC_NAME`, default `SC-Contracts`), `sap` (`SC-Contracts-SAP`, filtered by `SAP_ALLOWED_INSTITUTION_TYPE`/`SAP_ALLOWED_ORIGINS`) and `fd` (`Selfcare-FD`); plus `POST webhooks/notify` on the webhook service (`WEBHOOK_BASE_PATH`).
- E-mail via SMTP (Quarkus mailer) with JSON templates under `contracts/template/mail/` (`MAIL_TEMPLATE_*`). With several tenants, `config/TenantMailSettings` picks the mailer (named mailer `ar`/`pnpg`), sender, admin address, links, onboarding templates and mail flags of the execution tenant; `TestSendEmail` needs `X-Tenant-Id`.
- Behaviour flags per tenant (`config/TenantBehaviourSettings`): `force-institution-persist` (PNPG creates the institution without looking it up) and `notifications-enabled` (PNPG never publishes to the Event Hub topics or the webhook; its products declare no consumers either).
- Durable Task state in the Function App host storage account (`infra/resources/_modules/functions/function.tf`).

## Integrations

Generated clients from spec copies in `apps/onboarding-functions/src/main/openapi/`: `core` ([institution-ms](institution-ms.md), `MS_CORE_URL`), `user` ([user-ms](user-ms.md), `MS_USER_URL`), `document` ([document-ms](document-ms.md), `MS_DOCUMENT_URL`), `product` ([product](product.md), `MS_PRODUCT_URL`), `party_registry_proxy` ([registry-proxy](registry-proxy.md), `MS_PARTY_REGISTRY_URL`), `user_registry` (PDV, `USER_REGISTRY_URL`), `webhook-openapi` ([webhook](webhook.md)). Hand-written REST clients: `EventHubRestClient`, `WebhookRestClient`, `ExternalRestClient`/`ExternalTokenRestClient` (`PROD_FD_URL`).

Callers: [onboarding-ms](onboarding-ms.md), [onboarding-bff](onboarding-bff.md), [onboarding-cdc](onboarding-cdc.md) and APIM ([FN_VPN requirements](../specs/FN_VPN/REQUIREMENTS.md)).

Outbound calls of the generated clients carry `X-Tenant-Id` and a service token issued by [Auth](auth.md) for the execution tenant: `AuthenticationPropagationHeadersFactory` requests it from the tenant's M2M proxy (`POST /token/service`, `{"tenantId":"<T>"}`) with `MachineTokenClient` of `selfcare-sdk-m2m`, which caches it per tenant. Tokens are acquired only in activities and HTTP triggers (never in orchestrators, inputs or Durable history); an Auth/proxy failure fails the activity, which is retried by the Durable retry policy.

## Configuration

From `apps/onboarding-functions/src/main/resources/application.properties`, `apps/onboarding-functions/README.md` and `infra/resources/onboarding-functions/*`:

| Group | Variables |
|---|---|
| Tenant / JWT | `TENANT_REGISTRY_JSON` (`selfcare-sdk-tenant`: Mongo, JWT key, session audience, contracts storage, validated at startup), `TENANT_SUPPORTED_TENANTS`, `SELFCARE_TENANT_STRICT_DATA_ISOLATION`, `JWT_PUBLIC_KEY_<T>` (referenced by the registry), `JWT_ALLOWED_ISSUERS`, `JWT_TENANT_CLAIM_REQUIRED` |
| Service-token validation | audience from `TENANT_REGISTRY_JSON` `jwt.session.audience`, `SERVICE_TOKEN_ENFORCE` (default `false`), `JWT_LEGACY_SERVICE_TOKEN_ENABLED` (default `true`); function allowlist: `onboarding-functions.jwt.validation.service-allowed-operations` |
| Outbound service tokens | `M2M_TOKEN_ENDPOINT_<T>` (M2M proxy of each tenant, from the `m2m_proxy_endpoint` output of its auth stack; mandatory for every tenant when several are supported, `client/auth/TenantMachineTokenClients`). The single `M2M_TOKEN_ENDPOINT` is accepted only by single-tenant stacks, `M2M_ALLOW_INSECURE_HTTP=true`; tokens from Auth via `selfcare-sdk-m2m`, no local signing key |
| Mongo / clients | `MONGODB_CONNECTION_STRING_<T>` (referenced by the registry), `MONGODB_CONNECTION_URI`, `MS_CORE_URL`, `MS_USER_URL`, `MS_DOCUMENT_URL`, `MS_PRODUCT_URL`, `MS_PARTY_REGISTRY_URL`, `USER_REGISTRY_URL`, `USER_REGISTRY_API_KEY` |
| Per-tenant clients | `MS_CORE_URL_<T>`, `MS_USER_URL_<T>`, `MS_DOCUMENT_URL_<T>`, `MS_PRODUCT_URL_<T>`, `MS_PARTY_REGISTRY_URL_<T>` and `USER_REGISTRY_API_KEY_<T>` (referenced by the registry `userRegistry.apiKeyEnvVar`): mandatory for every tenant when several are supported, ignored by single-tenant stacks |
| Storage | `BLOB_STORAGE_ACCOUNT_NAME_PRODUCT`, `BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_PRODUCT`, `STORAGE_CONTAINER_PRODUCT`, `BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_CONTRACT_<T>` (referenced by the registry contracts storage) |
| Notifications | `EVENT_HUB_BASE_PATH`, `STANDARD_TOPIC_NAME`, `SAP_TOPIC_NAME`, `FD_TOPIC_NAME`, `*_SHARED_ACCESS_KEY_NAME`, `EVENTHUB_SC_CONTRACTS_*_WO_KEY_LC`, `STANDARD_NOTIFICATION_RELATED_DOCUMENTS_ENABLED`, `MINUTES_THRESHOLD_FOR_UPDATE_NOTIFICATION`, `WEBHOOK_BASE_PATH` |
| Mail | `MAIL_SERVER_HOST`, `MAIL_SERVER_PORT`, `MAIL_SERVER_USERNAME`, `MAIL_SERVER_PASSWORD`, `MAIL_SERVER_SSL`, `MAIL_SENDER_ADDRESS`, `MAIL_DESTINATION_TEST*`, `MAIL_TEMPLATE_*`, `MAIL_*_LINK`, `SELFCARE_URL`, `EMAIL_SERVICE_AVAILABLE` |
| Per-tenant mail | `MAIL_SERVER_USERNAME_<T>`, `MAIL_SERVER_PASSWORD_<T>` (required only when the tenant sends mail), `MAIL_SENDER_ADDRESS_<T>`, `ADDRESS_EMAIL_NOTIFICATION_ADMIN_<T>`, `EMAIL_SERVICE_AVAILABLE_<T>`, `PAGOPA_LOGO_ENABLE_<T>`, `USER_MS_SEND_MAIL_<T>`, `MAIL_TEMPLATE_{COMPLETE,REGISTRATION,REGISTRATION_AGGREGATOR,REGISTRATION_USER,REGISTRATION_USER_NEW_MANAGER}_PATH_<T>`, `SELFCARE_URL_<T>`, `SELFCARE_ADMIN_NOTIFICATION_URL_<T>`, `MAIL_{ONBOARDING_CONFIRMATION,USER_CONFIRMATION,CONTRACT_UPDATE_CONFIRMATION,ONBOARDING_REJECTION}_LINK_<T>`, `MAIL_ONBOARDING_URL_<T>`: mandatory for every tenant when several are supported (validated at startup, `config/TenantMailSettings`), ignored by single-tenant stacks. SMTP host/port/TLS, test destination and the other templates stay global. A new tenant also needs a named mailer in code |
| Per-tenant behaviour | `FORCE_INSTITUTION_PERSIST_<T>`, `NOTIFICATIONS_ENABLED_<T>` (`true`/`false`): mandatory for every tenant when several are supported (validated at startup, `config/TenantBehaviourSettings`); single-tenant stacks use `FORCE_INSTITUTION_PERSIST` and always send notifications |
| Signature / FD | `PAGOPA_SIGNATURE_SOURCE` (`disabled`/`local`/`aruba`), `NAMIRIAL_*` (the contract signature is applied by document-ms, per tenant), `PROD_FD_URL`, `FD_TOKEN_*`, `BYPASS_CHECK_ORGANIZATION` (AR-only `checkOrganization` endpoint) |
| Workflow tuning | `RETRY_MAX_ATTEMPTS`, `FIRST_RETRY_INTERVAL`, `BACKOFF_COEFFICIENT`, `AGGREGATE_BATCH_SIZE`, `MAX_BATCHES_BEFORE_CONTINUE`, `AGGREGATE_BATCH_DELAY_SECONDS`, `USER_MS_SEND_MAIL`, `FORCE_INSTITUTION_PERSIST` |

## Multitenancy

- Every HTTP call must carry `X-Tenant-Id` (case-insensitive lookup, `context/TenantContext`) that is in `TENANT_SUPPORTED_TENANTS`; the JWT `tenant_id` claim must match it. A token without the claim (PNPG SPID hub, AR backstage) is attributed to the `X-Tenant-Id` tenant, whose key verified the signature, unless `JWT_TENANT_CLAIM_REQUIRED=true`; service tokens always need the claim. The startup logs a warning when several tenants share the same JWT key. The claim rules (normalization, supported tenants, fallback tenant) are the shared `JwtTenantClaimResolver` of [selfcare-sdk-tenant](../libs/selfcare-sdk-tenant.md), the same used by `selfcare-sdk-security`.
- The tenant is passed as orchestration input and reopened in the orchestrator (`TenantContext.open`); a mismatch with the onboarding's `tenantId` fails the orchestration ("Conflicting tenant context"). The same applies to `DeleteInstitutionAndUserOnboarding` (input `{onboardingId, tenantId}`) and to `NotificationsSender` (`tenantId` in the resend filters); every activity reading Mongo receives the tenant in its input, because the Mongo database is resolved per tenant and fails without a tenant context.
- Downstream services are routed per tenant (`client/routing`): with several supported tenants, `TenantRoutingFilter` (registered on every generated client of institution-ms, user-ms, document-ms, product-ms and party-registry-proxy) rewrites the request from the static `MS_*_URL` onto `MS_*_URL_<T>` of the `X-Tenant-Id` just propagated (fallback: execution tenant). A request that does not start with the static URL fails instead of reaching a non-tenant URL. The user registry (PDV) has one URL for every tenant: `UserRegistryApiKeyFilter` replaces the static `x-api-key` with the key of the execution tenant (`TenantRegistry.userRegistryApiKey`). Missing URLs or keys fail the startup (`TenantRegistryStartupValidator`); single-tenant stacks keep the static URLs and key.
- Contract storage is selected per tenant; each stack sets `TENANT_SUPPORTED_TENANTS` to its own tenant and loads only its tenant public key.
- `SELFCARE_TENANT_STRICT_DATA_ISOLATION` defaults to `false` (documents without `tenantId` are attributed to the current tenant), unlike onboarding-ms which is always strict on the same `onboardings` collection. Enable it only after `backfill_tenant_id.py --verify` (Step 1) is clean on `onboardings`/`tokens` and no pre-migration Durable orchestration is in flight. The AR backfill was verified clean on DEV, UAT and PROD on 2026-11-12 (SELC-9711); PNPG had no untagged documents.
- Whole-entity writes (`OnboardingRepository.persist/persistOrUpdate/update`) stamp the current tenant on an onboarding without `tenantId` and reject one of another tenant (`TenantDataIsolation.tenantForWrite`, like `validateTenant` in onboarding-ms). Without a tenant in context the value is left unchanged. This keeps new aggregate onboardings (`CONFIRMATION_AGGREGATE`) tagged even if their aggregator is a legacy untagged document.

See [multitenancy](../multitenancy.md), [MULTITENANT Step 2](../specs/MULTITENANT/Step_2/ARCHITECTURE.md) and [Storage identification](../specs/MULTITENANT/Step_2/Storage_identification.md).

## Build, run and test

```bash
mvn --projects :onboarding-functions --also-make package -DskipTests   # build
mvn -f apps/onboarding-functions/pom.xml test                          # unit tests
mvn -f apps/onboarding-functions/pom.xml package quarkus:run           # local Functions host (needs Azurite, see README)
# Cucumber (needs Docker, from apps/onboarding-functions)
docker compose -f src/test/resources/docker-compose.yml up -d
mvn test -q -Dtest=it.pagopa.selfcare.onboarding.steps.OnboardingFunctionStep \
  -Dsurefire.parallel=none -Dsurefire.threadCount=1 -Dsurefire.failIfNoSpecifiedTests=false
```

- Cucumber runner `it.pagopa.selfcare.onboarding.steps.OnboardingFunctionStep`, feature `onboarding-fn.feature` (`@tenant-isolation` scenarios check that a PNPG onboarding is written to the PNPG database `selcOnboardingPnpg` only and uses the PNPG M2M endpoint); the compose stack starts Mongo, Azurite, MockServer, user-ms, institution-ms, document-ms and the function host (port 8090). Test-image config overrides live in `src/test/resources/fn/`; CI downloads `products.json` into `src/test/resources/blobStorageInit/` (`integration_tests_onboarding_functions.yml`).
- See [testing](../testing.md).

## Deployment

- Terraform module `infra/resources/_modules/functions` (Function App, service plan, subnet, private endpoint `<name>-pep`, optional public access via `enable_function_app_public_network_access`, default `false`); stacks `infra/resources/onboarding-functions/{dev,uat,prod}-{ar,pnpg,shared}`. The function key is in Key Vault (`fn-onboarding-primary-key`).
- PR checks: `pr_onboarding_functions.yml` (`call_code_review.yml`), `pr_onboarding_infra_functions.yml`.
- Release: `release_functions.yml` → `call_release_functions.yml` (infra apply, then `mvn ... package` and `quarkus:deploy` to `selc-<env>[-pnpg]-onboarding-fn`); triggered for AR, PNPG and shared by `trigger_release_onboarding.yml`.
- See [CI/CD](../ci-cd.md) and [infrastructure](../infrastructure.md).

### Shared AR+PNPG function (parallel-run, SELC-9897)

- Stacks `infra/resources/onboarding-functions/{dev,uat,prod}-shared` create a **new** Function App `selc-<e>-onboarding-shared-fn` (own RG, subnet `10.1.163.0/24`, private endpoint, storage account `selc<e>onboardingsharedst` — explicit override, the derived name would exceed 24 chars — and plan) in the AR environment (AR VNet/CAE, NAT, Key Vault). Own state key `...onboarding-functions.<env>-shared.tfstate`; the legacy `*-ar` / `*-pnpg` stacks are untouched and remain the only owner of their resources (the shared prod stack does not manage the NAT association, owned by `prod-ar`).
- Per-tenant config in `TENANT_REGISTRY_JSON`: AR (documents storage) and PNPG (checkout storage, PNPG managed identity), `JWT_PUBLIC_KEY` (AR KV) and `JWT_PUBLIC_KEY_PNPG` (PNPG KV), `TENANT_SUPPORTED_TENANTS=AR,PNPG`, Mongo per tenant (`MONGODB_CONNECTION_STRING_AR` from the AR KV, `_PNPG` from the PNPG KV), `M2M_TOKEN_ENDPOINT_AR`/`_PNPG` from the auth `dev-ar`/`dev-pnpg` states (same per env). The function key secret is `fn-onboarding-shared-primary-key` (distinct from legacy); the module grants access also to the PNPG Key Vault (`additional_key_vault_ids`).
- No double processing: the code has only HTTP triggers (no external queues) and two timers. The new app has its own storage account (separate Durable queues/tables), its own task hub (`SharedOnboardingHub`, via `AzureFunctionsJobHost__extensions__durableTask__hubName`, since `host.json` hardcodes `JavaTestHub`), and the timers are disabled while `parallel_run_disable_timers = true` (default). No traffic (APIM, onboarding-cdc, ms) is routed to it: the cutover is out of scope.
- Promotion: DEV → UAT → PROD through `pr_onboarding_infra_functions.yml` and `release_functions.yml` with `target=shared` (infra apply, then code deploy to `selc-<e>-onboarding-shared-fn`, same `<env>-cd` GitHub environments/approvals as AR and PNPG); `trigger_release_onboarding.yml` triggers it together with AR and PNPG.
- Rollback: legacy functions are never modified, so rollback is removing the new app: `terraform destroy` on the `<env>-shared` stack (or remove the directory and apply), then delete the secret `fn-onboarding-shared-primary-key` if kept. Do this before any traffic cutover; after a cutover, first route traffic back to the legacy URLs.
- Limit: Mongo, M2M and the JWT tenant are routed per tenant (SELC-9920); microservice URLs, the PDV key and mail (SMTP credentials, sender, links, templates, flags) and the behaviour flags (institution persist, notifications) are configured per tenant (SELC-9921, values copied from the legacy `-ar`/`-pnpg` stacks), but the PNPG URLs keep the current AR targets of this parallel-run stack. The remaining single-valued settings (Event Hub keys and consumer filters, webhook, FD) are taken from AR and used only by AR, since notifications are disabled for PNPG.

### AR function serving PNPG (cutover, SELC-9898)

- DEV: the `dev-ar` stack turns the AR Function App `selc-d-onboarding-fn` multitenant (`TENANT_SUPPORTED_TENANTS=AR,PNPG`, same app, storage, task hub and timers). PNPG settings are copied from the legacy `dev-pnpg` stack: Mongo, PDV key, JWT key and SMTP from the PNPG Key Vault, contracts on the PNPG checkout storage (`selc-d-contracts-blob`, PNPG managed identity attached to the app), `MS_*_URL_PNPG` on the PNPG CAE services (`MS_DOCUMENT_URL_PNPG` is never called: PG institutions skip contracts), `M2M_TOKEN_ENDPOINT_PNPG` from the auth `dev-pnpg` state (the PNPG M2M proxy allows the AR Function subnet). Its system identity can read the PNPG Key Vault (`additional_key_vault_ids`).
- The function key is also copied into the PNPG Key Vault as `fn-onboarding-ar-primary-key` (the legacy PNPG key keeps `fn-onboarding-primary-key`), so the PNPG callers (onboarding-ms, onboarding-cdc, onboarding-bff) can be repointed to the AR Function; until then the legacy PNPG Function keeps serving PNPG and remains the rollback target.
- With several tenants every per-tenant setting is mandatory: a missing `_PNPG` value fails the startup, AR included.

## References

- [apps/onboarding-functions/README.md](../../apps/onboarding-functions/README.md)
- [FN_VPN requirements](../specs/FN_VPN/REQUIREMENTS.md), [architecture](../specs/FN_VPN/ARCHITECTURE.md), [security](../specs/FN_VPN/SECURITY.md)
- [MULTITENANT specs](../specs/MULTITENANT/DESIGN_REVIEW.md), [onboarding-ms](onboarding-ms.md), [onboarding-cdc](onboarding-cdc.md)
- [Architecture](../architecture.md), [specs index](../specs/README.md)
