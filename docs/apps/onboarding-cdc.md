# onboarding-cdc

> Quarkus change-data-capture consumer that watches the `selcOnboarding.onboardings` collection and turns onboarding changes into notifications (via onboarding-functions) and registry index updates (via registry-proxy).

| | |
|---|---|
| Path | `apps/onboarding-cdc` |
| Stack | Quarkus 3.36.2, Java 17, reactive (Mutiny + reactive MongoDB client) |
| Type | CDC consumer |
| Tenants | Both stacks exist; the watch is enabled only on `*-ar` and releases ship AR only |
| Infra | `infra/resources/onboarding-cdc/` |

## Responsibilities

- Watch MongoDB change streams on `onboardings` (database `selcOnboarding`).
- When an onboarding becomes `COMPLETED` or `DELETED`, call the onboarding-functions `Notification` HTTP function, which publishes the event to the notification topics (see [onboarding-functions](onboarding-functions.md#data-and-messaging)).
- Keep the onboarding search index of [registry-proxy](registry-proxy.md) up to date.
- Persist the last processed resume token of each stream so that both streams restart where they stopped.

## Architecture

Single Maven module, package `it.pagopa.selfcare.onboarding` (`apps/onboarding-cdc/src/main/java`):

| Class / package | Role |
|---|---|
| `event/CdcLifecycle` | Starts the streams on `StartupEvent` |
| `event/OnboardingCdcService` | Opens the two change streams, filters events, stores the resume token, exits the app on stream failure (`Quarkus.asyncExit`) |
| `event/NotificationService` | Calls `NotificationsApi.apiNotificationPost` on onboarding-functions with retry/backoff |
| `event/RegistryIndexService` | Calls `OnboardingApi.updateOnboardingIndex` on registry-proxy |
| `event/{config,constant,entity,mapper}` | Table client config, constants, `Onboarding` entity, mappers |
| `context/TenantContext`, `client/auth` | Mandatory deployment tenant and outgoing tenant/function-key headers; the service token is added by `MachineTokenRequestFilter` |

Depends on [selfcare-onboarding-sdk-product](../libs/selfcare-onboarding-sdk-product.md) and `selfcare-sdk-m2m` (`apps/onboarding-cdc/pom.xml`).

```mermaid
flowchart LR
  MS[onboarding-ms] --> DB[(selcOnboarding.onboardings)]
  DB -- change stream 1: COMPLETED / DELETED --> CDC[onboarding-cdc]
  DB -- change stream 2: status != REQUEST --> CDC
  CDC -- resume tokens --> TBL[(Azure Table CdCStartAt)]
  CDC -- POST /token/service :8082 --> AUTH[auth, same CAE]
  CDC -- POST /api/Notification?queueEvent=ADD or UPDATE --> FN[onboarding-functions]
  CDC -- updateOnboardingIndex --> REG[registry-proxy]
```

## API

No REST API of its own (only Quarkus health endpoints). Not exposed through APIM.

## Data and messaging

Two change streams on `selcOnboarding.onboardings` (`event/OnboardingCdcService`), both on `insert`, `update` and `replace` with full document lookup:

| Stream | Filter | Action | Resume |
|---|---|---|---|
| Notification | `fullDocument.status` in `COMPLETED`, `DELETED` | `Notification` function with `queueEvent`: `ADD` for a `COMPLETED` onboarding, `UPDATE` when `updatedAt` is more than `ONBOARDING-CDC-MINUTES-THRESHOLD-FOR-UPDATE-NOTIFICATION` minutes after `activatedAt` or the status is `DELETED`. Updates that only set `contractUpdateRequiredAt` are skipped (the resume token is still saved). | Azure Table `CdCStartAt` (`START_AT_TABLE_NAME`), row `0001`, saved after each successful call |
| Registry index | `status != REQUEST` and `workflowType` not in `USERS`, `CONTRACT_UPDATE` | `updateOnboardingIndex` on registry-proxy | Same table, dedicated row `0002`, saved after each successful call |

Events of each stream are processed one at a time (`transformToUniAndConcatenate`): the resume token advances only after the call succeeded. When Auth is unavailable or retries (`ONBOARDING-CDC-RETRY`) are exhausted the stream stops without advancing the checkpoint and the application exits (`Quarkus.asyncExit`); on restart both streams resume from their stored token and the failed event is processed again (at-least-once). Calls are skipped when `ONBOARDING-CDC-MONGODB-WATCH-ENABLED` is `false` (default); the resume token still advances.

## Integrations

Generated clients from spec copies in `apps/onboarding-cdc/src/main/openapi/`:

| Spec copy | Client | Target (env var) |
|---|---|---|
| `onboarding_functions.json` | `NotificationsApi` | [onboarding-functions](onboarding-functions.md) (`ONBOARDING_FUNCTIONS_URL`) |
| `party_registry_proxy.json` | `OnboardingApi` | [registry-proxy](registry-proxy.md) (`PARTY_REGISTRY_PROXY_URL`) |

Every call sends `X-Tenant-Id` (the deployment tenant) and a service token issued by Auth for that tenant (`selfcare-sdk-m2m`, cached per tenant). The token is requested from the internal M2M listener of the Auth app in the CDC's own CAE (`http://selc-<env>[-pnpg]-auth-ms-ca:8082/token/service`), not through the proxy used by the Functions. Calls to onboarding-functions also send the function key; no `x-selfcare-uid` is sent, so onboarding-functions derives the caller from the token `uid` claim. Recipients authorize the operation (`Notification`, `updateOnboardingIndex`) through their service-token allowlists.

## Configuration

From `apps/onboarding-cdc/src/main/resources/application.properties` and `infra/resources/onboarding-cdc/*`:

| Group | Variables |
|---|---|
| Mongo / watch | `MONGODB-CONNECTION-STRING`, `ONBOARDING-CDC-MONGODB-WATCH-ENABLED` |
| Resume token table | `START_AT_TABLE_NAME`, `STORAGE_CONNECTION_STRING` or `AZURE_STORAGE_ACCOUNT_NAME` + `AZURE_CLIENT_ID` (managed identity) |
| Retry / notification | `ONBOARDING-CDC-RETRY`, `ONBOARDING-CDC-RETRY-MIN-BACKOFF`, `ONBOARDING-CDC-RETRY-MAX-BACKOFF`, `ONBOARDING-CDC-MINUTES-THRESHOLD-FOR-UPDATE-NOTIFICATION` |
| Clients | `ONBOARDING_FUNCTIONS_URL`, `NOTIFICATION-FUNCTIONS-API-KEY` (Key Vault `fn-onboarding-primary-key`), `PARTY_REGISTRY_PROXY_URL` |
| Service tokens | `M2M_TOKEN_ENDPOINT` (Auth M2M listener of the CAE, required), `M2M_ALLOW_INSECURE_HTTP` (`true` for the HTTP listener) |
| Tenant | `ONBOARDING_CDC_TENANT` (required, `AR` or `PNPG`, no default), `SUPPORTED_TENANTS` (default `AR,PNPG`) |
| Observability | `APPLICATIONINSIGHTS_CONNECTION_STRING` |

## Multitenancy

- Each deployment watches the database of a single tenant and change events carry no tenant: the tenant is a deployment property (`ONBOARDING_CDC_TENANT`), set in all six stacks. Startup fails when it is missing or not supported.
- The same tenant is used for `X-Tenant-Id` and for the service token; onboarding-functions validates that the token `tenant_id` matches `X-Tenant-Id`.
- The watch is enabled only on `*-ar` stacks (`ONBOARDING-CDC-MONGODB-WATCH-ENABLED=true`), `false` on `*-pnpg`.

See [multitenancy](../multitenancy.md) and [MULTITENANT Step 2](../specs/MULTITENANT/Step_2/ARCHITECTURE.md).

## Build, run and test

```bash
mvn -f apps/onboarding-cdc/pom.xml clean package    # build
mvn -pl apps/onboarding-cdc test                     # unit tests (from repo root)
mvn -f apps/onboarding-cdc/pom.xml quarkus:dev      # dev mode (needs Mongo replica set + storage)
```

No Cucumber suite. See [testing](../testing.md).

## Deployment

- Container App `selc-<env>-onboarding-cdc`, image `selfcare-onboarding-cdc`; stacks `infra/resources/onboarding-cdc/{dev,uat,prod}-{ar,pnpg}`.
- PR checks: `pr_onboarding_cdc.yml` (`call_code_review.yml`), `pr_onboarding_infra_cdc.yml`.
- Release: `trigger_release_onboarding.yml` releases onboarding-cdc on **AR only** (together with onboarding-ms and onboarding-functions) through `call_release_app.yml`.
- See [CI/CD](../ci-cd.md) and [infrastructure](../infrastructure.md).

## References

- [apps/onboarding-cdc/README.md](../../apps/onboarding-cdc/README.md)
- [onboarding-functions](onboarding-functions.md), [onboarding-ms](onboarding-ms.md), [registry-proxy](registry-proxy.md)
- [FN_VPN requirements](../specs/FN_VPN/REQUIREMENTS.md) and [security](../specs/FN_VPN/SECURITY.md) (onboarding-cdc as caller of the Function App)
- [MULTITENANT specs](../specs/MULTITENANT/DESIGN_REVIEW.md), [architecture](../architecture.md)
