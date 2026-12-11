# Onboarding Functions

Repository that contains Azure functions designed for onboarding asynchronous flow activities.
These functions handle all asynchronous activities related to preparing and completing the onboarding process. Indeed, they are activated by the onboarding microservice upon receiving an onboarding request.

1. StartOnboardingOrchestration:

It is triggered by http request at GET or POST `/api/StartOnboardingOrchestration?onboardingId={onboardingId}` where onboardingId is a reference to onboarding which you want to process.

### HTTP requester traceability

Every HTTP trigger calls `HttpFunctionGuard.authorize(...)` first: it validates the
bearer JWT (see below) and writes an Application Insights trace whose caller
identity comes **only from signed JWT claims**, never from client-controlled
headers.

| `customDimensions` | Source | Notes |
|--------------------|--------|-------|
| `userId` | `uid` claim | Same property name as before, existing queries keep working |
| `tenant` | `tenant_id` claim, or the function default for tokens without it | `AR` / `PNPG`: the Personal Data Vault that owns `userId` (a PNPG `userId` is not found on the AR PDV) |
| `tenantSource` | - | `claim` if read from the token, `default` if attributed by `JWT_DEFAULT_TENANT` (e.g. PNPG tokens from the SPID hub) |
| `issuer` | `iss` claim | `SPID`, `PAGOPA` |
| `clientId` | `client_id` claim | Entry channel: `selfcare-fe` (SPID/CIE login), `selfcare-saml` (internal SAML login), `apim` (APIM-minted token); absent for legacy tokens |
| `subscriptionId`, `productId` | `subscription_id`, `product_id` claims | APIM subscription and product that originated the call |
| `declaredUserId`, `declaredUserIdMismatch` | `x-selfcare-uid` header | Legacy, untrusted header: tracked only for auditing when present |

The `x-selfcare-uid` header is no longer required nor used as identity: a request
with `x-selfcare-uid: pippo` is attributed to the `uid` of its token and flagged
with `declaredUserIdMismatch=true`. To follow a call across services (FE ->
APIM -> BFF/onboarding-ms -> functions) use the distributed tracing that the
Application Insights agent already propagates (`operation_Id`, W3C `traceparent`).

```kusto
// Who called the HTTP triggers, through which channel
traces
| where cloud_RoleName contains "onboarding-fn" and message endswith "HTTP trigger processed a request"
| extend functionName = tostring(customDimensions.functionName),
         tenant = tostring(customDimensions.tenant),
         userId = tostring(customDimensions.userId),
         clientId = tostring(customDimensions.clientId),
         subscriptionId = tostring(customDimensions.subscriptionId)
| summarize calls = count() by functionName, tenant, clientId, subscriptionId, userId
| order by calls desc

// Requests whose declared header differs from the verified identity
traces
| where customDimensions.declaredUserIdMismatch == "true"
| project timestamp, operation_Id, functionName = tostring(customDimensions.functionName),
          userId = tostring(customDimensions.userId),
          declaredUserId = tostring(customDimensions.declaredUserId)

// Full call chain of a single invocation
union requests, dependencies, traces, exceptions
| where operation_Id == "<operation_Id>"
| project timestamp, itemType, cloud_RoleName, name, message, resultCode
| order by timestamp asc
```

### HTTP trigger authentication

All twelve HTTP triggers require three independent credentials: the Azure Function
key, `X-Tenant-Id`, and `Authorization: Bearer <jwt>`. The JWT must use RS256, be
signed by the public key configured for the header tenant, contain an unexpired
`exp`, an allowed `iss`, `uid`, and a matching `tenant_id`. Tokens without
`tenant_id` are attributed to `JWT_DEFAULT_TENANT`, which must still match the
header; set `JWT_TENANT_CLAIM_REQUIRED=true` to reject them. The legacy PNPG SPID hub
does not emit the claim (the PNPG stacks set `JWT_DEFAULT_TENANT=PNPG`), and neither do the Area Riservata
backstage tokens (`iss=PAGOPA`) used to approve onboardings, so the AR stacks set
`JWT_DEFAULT_TENANT=AR`. This is safe because each stack only loads the public key
of its own tenant, so a token without the claim must still be signed by that
tenant's key. `JWT_DEFAULT_TENANT` has no code default: when it is unset, tokens
without `tenant_id` are rejected with `401`. This fallback is temporary: once every issuer emits
`tenant_id`, enable `JWT_TENANT_CLAIM_REQUIRED`. Missing or unsupported
tenant context returns `400`; JWT failures return `401` with
`WWW-Authenticate: Bearer`. Validation runs before request parsing, telemetry with
application data, service calls, or Durable orchestration scheduling.

Configure `TENANT_REGISTRY_JSON`, `TENANT_SUPPORTED_TENANTS`, the public key variable
referenced by the registry (`JWT_PUBLIC_KEY_<TENANT>`), and `JWT_ALLOWED_ISSUERS`
per stack.

### Tenant registry

Supported tenants, JWT public keys, the audience accepted on inbound service tokens and the
contracts storage come from the shared `selfcare-sdk-tenant` `TenantRegistry`
(`tenant.registry.json`, set through the `TENANT_REGISTRY_JSON` environment variable,
generated by Terraform from `module.local.config.tenant_registry`). There is no
hardcoded tenant list: with an empty registry every tenant is rejected (fail closed).

```json
{
  "AR": {
    "jwt": {
      "publicKeyEnvVar": "JWT_PUBLIC_KEY_AR",
      "session": { "audience": "api.dev.selfcare.pagopa.it" }
    },
    "storages": {
      "contracts": {
        "account": "<storage account>",
        "container": "sc-d-documents-blob",
        "pathPrefix": "",
        "authentication": {
          "type": "MANAGED_IDENTITY",
          "managedIdentityClientIdEnvVar": "BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_CONTRACT_AR"
        }
      }
    }
  }
}
```

`jwt.session.audience` is the `aud` expected on the service tokens received by the HTTP
triggers (same field Auth uses to issue them); a tenant without it fails with an error (no
fallback to another tenant). `TENANT_SUPPORTED_TENANTS` (same variable as onboarding-ms, product and
webhook; default `AR,PNPG`) restricts the registry tenants enabled
on the stack.

### Outbound service tokens

The functions no longer sign JWTs. Every outbound call of the generated clients carries
`X-Tenant-Id` and a short-lived service token issued by Auth for the tenant of the
execution (`client/auth/AuthenticationPropagationHeadersFactory`). The token is requested
through the M2M proxy of the tenant with `MachineTokenClient` of `selfcare-sdk-m2m` (the
SDK REST-client filter needs RESTEasy Reactive and is excluded), cached per tenant by the
SDK and acquired only inside activities and HTTP triggers, never in orchestrators: no token
is stored in Durable inputs, outputs or history. If Auth or the proxy is unavailable the
call fails, so the activity fails and the Durable retry policy applies.

| Variable | Meaning |
|---|---|
| `M2M_TOKEN_ENDPOINT` | Proxy endpoint, from the `m2m_proxy_endpoint` output of the tenant auth stack (Terraform `terraform_remote_state`) |
| `M2M_ALLOW_INSECURE_HTTP` | `true`: the proxy is plain HTTP on the private CAE load balancer |

The registry is validated at startup (`config/TenantRegistryStartupValidator`, same
pattern as document-ms): an invalid JSON, a supported tenant without the `contracts`
storage or without `jwt.session.audience` stops the application instead of failing the
first request.

#### Strict tenant data isolation

`SELFCARE_TENANT_STRICT_DATA_ISOLATION` (default `false`, generated by Terraform from
`module.local.config.strict_tenant_data_isolation`) controls documents without
`tenantId`:

- `false`: onboarding queries match `tenantId` equal to the current tenant **or**
  missing, and a persisted onboarding (or notification payload) without `tenantId` is
  attributed to the current tenant. This keeps legacy documents and Durable
  orchestrations started before the migration working.
- `true`: queries match only the current tenant; an onboarding without `tenantId`
  makes the orchestration fail and the notification triggers return `400`.

The default differs on purpose from onboarding-ms, which always filters
`tenantId = <tenant>` on the same `onboardings` collection: the functions also resume
Durable orchestrations and process documents created before the Step 1 backfill.
Before setting `strict_tenant_data_isolation = true` in
`infra/resources/_modules/local-env/locals.tf` for an environment:

1. run `docs/specs/MULTITENANT/Step_1/scripts/backfill_tenant_id.py --verify` and check
   that no document in `selcOnboarding.onboardings` and `selcOnboarding.tokens` lacks
   `tenantId`;
2. make sure no Durable orchestration started before the migration is still running.

Keep the Azure Function key enabled: bearer
authentication is an additional control, not a replacement.

### Contract Signature

You can enable the signature inside contracts when there are builded setting PAGOPA_SIGNATURE_SOURCE env (default value is `disabled`) as `local` if you want to use Pkcs7HashSignService or `aruba` for ArubaPkcs7HashSignService. Look at this [README](../../libs/onboarding-sdk-crypto/README.md) for more informations.


## Running locally


### Install the Azure Functions Core Tools

Follow this [guide](https://learn.microsoft.com/en-us/azure/azure-functions/functions-run-local?tabs=macos%2Cisolated-process%2Cnode-v4%2Cpython-v2%2Chttp-trigger%2Ccontainer-apps&pivots=programming-language-java) for recommended way to install Core Tools on the operating system of your local development computer.

### Configuration Properties

Before running you must set these properties as environment variables.


| **Property**                                                           | **Environment Variable**   | **Default** | **Required** |
|------------------------------------------------------------------------|----------------------------|-------------|:------------:|
| quarkus.mongodb.connection-string<br/>                                 | MONGODB_CONNECTION_URI     |             |     yes      |
| quarkus.openapi-generator.user_registry_json.auth.api_key.api-key<br/> | USER_REGISTRY_API_KEY      |             |     yes      |
| quarkus.rest-client."*.user_registry_json.api.UserApi".url<br/>        | USER_REGISTRY_URL          |             |     yes      |
| tenant.registry.json<br/>                                             | TENANT_REGISTRY_JSON       | `{}`        |     yes      |
| tenant.supported-tenants<br/>                                         | TENANT_SUPPORTED_TENANTS | `AR,PNPG` | per stack |
| selfcare.tenant.strict-data-isolation<br/>                            | SELFCARE_TENANT_STRICT_DATA_ISOLATION | false | no     |
| (referenced by `jwt.publicKeyEnvVar`)                                 | JWT_PUBLIC_KEY_AR / JWT_PUBLIC_KEY_PNPG |  | per stack |
| onboarding-functions.jwt.validation.allowed-issuers<br/>              | JWT_ALLOWED_ISSUERS        | SPID,PAGOPA | yes          |
| onboarding-functions.jwt.validation.default-tenant<br/>               | JWT_DEFAULT_TENANT         | none (stacks: own tenant) | no      |
| onboarding-functions.jwt.validation.tenant-claim-required<br/>        | JWT_TENANT_CLAIM_REQUIRED  | false       | no           |

### Blob storage authentication

The application supports both connection-string and Managed Identity authentication for product and contract/document blob storage.
When the connection string is empty, configure the corresponding storage account name and managed identity client id:

| **Storage** | **Account Environment Variable** | **Managed Identity Client ID Environment Variable** |
|-------------|----------------------------------|-----------------------------------------------------|
| Product | BLOB_STORAGE_ACCOUNT_NAME_PRODUCT | BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_PRODUCT |

Before enabling this in Azure, the Function App must have the referenced user-assigned managed identities attached by infrastructure.
Local and Cucumber integration tests must set connection strings explicitly for Azurite; Azure environments must leave them unset. The main `application.properties` does not declare connection-string properties, while test properties provide them explicitly.

#### Contract/document storage (per tenant)

The contract blob container (mail templates under `contracts/template/mail/...`, logo under `resources/logo.png`) is read through the `storages.contracts` entry of the tenant of the running orchestration in the tenant registry, the same binding used by `document-ms`. The tenant comes from the orchestration payload (or from the persisted onboarding for activities that receive only its id).
If the tenant has no `contracts` storage the read fails closed with `No contract storage configured for tenant <TENANT>`; there is no fallback to another tenant. `tenant.storage.mandatory-keys=contracts` makes the registry reject, at load time, a supported tenant without it.

`authentication.type` is `MANAGED_IDENTITY` in Azure (client id read from the variable named by `managedIdentityClientIdEnvVar`, e.g. `BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_CONTRACT_AR`) or `CONNECTION_STRING` for local/Azurite tests (`connectionStringEnvVar`). The optional `pathPrefix` is applied to every blob path with the same rules as `document-ms` (normalized, `..`, absolute paths and control characters are rejected).


### Custom settings

Set `STANDARD_NOTIFICATION_RELATED_DOCUMENTS_ENABLED=true` to add the optional flat `relatedDocuments` array to the standard `SC-Contracts` topic. The default is `false`, so the existing queue payload remains unchanged until the consumer is ready. SAP and webhook payloads are never enriched by this flag.

Each item contains its document identifier, logical and physical names, lower-case document type, MIME type, creation timestamp and full storage path. The array is a full snapshot of ATTACHMENT and USER documents linked to the root onboarding; if none exists, it is empty.

### Local settings
Under the path "apps/onboarding-functions" you should check the presence of "local.settings.json".<br>
If it's not present than you should add a file named "local.settings.json", containing the following json:<br>
```json
{
  "IsEncrypted": false,
  "Values": {
    "AzureWebJobsStorage": "UseDevelopmentStorage=true",
    "FUNCTIONS_WORKER_RUNTIME": "java"
  }
}
```

### Storage emulator: Azurite

Use the Azurite emulator for local Azure Storage development. Once installed, you must create `selc-d-contracts-blob` and `selc-d-product` container. Inside last one you have to put products.json file.

([guide](https://learn.microsoft.com/en-us/azure/storage/common/storage-use-azurite?tabs=visual-studio))

### Install dependencies

At project root you must install dependencies:

```shell script
./mvnw install
```

### Packaging

The application can be packaged using:
```shell script
./mvnw package
```

It produces the `onboarding-functions-1.0.0-SNAPSHOT.jar` file in the `target/` directory.

### Start application

```shell script
./mvnw package quarkus:run
```

If you want enable debugging you must add -DenableDebug

```shell script
./mvnw quarkus:run -DenableDebug
```
You can follow this guide for debugging application in IntelliJ https://www.jetbrains.com/help/idea/tutorial-remote-debug.html

## Cucumber integration tests in IntelliJ

The Cucumber suite exercises the Functions Host running in the Docker integration stack; it does not use the development configuration or credentials of an Azure environment.

### Prerequisites

- Docker must be running and able to pull the images used by `src/test/resources/docker-compose.yml` (access to `ghcr.io/pagopa` may be required).
- Maven dependencies must be available. If required by the Docker build, configure the local Maven settings in `~/.m2/settings.xml`.

Start the stack from the repository root:

```shell
docker compose -f apps/onboarding-functions/src/test/resources/docker-compose.yml up --build
```

The stack starts MongoDB, Azurite, MockServer, User MS, Institution MS, Document MS and the Function Host. The Function endpoint used by the feature is `http://localhost:8090`.

The feature generates short-lived, test-only RS256 caller tokens at runtime. It
checks the valid path plus missing/malformed JWT, missing/unsupported tenant and
token/header tenant mismatch, including that rejected requests do not change the
onboarding status. Do not add a long-lived JWT to the integration env file.

> **Test data only:** all environment variables, keys, tokens, connection strings, fixtures and databases used by this stack are fake/local test data. MongoDB and Azurite run in Docker and are not connected to Azure or to a real database.

### IntelliJ run configuration

Create a **Cucumber Java** configuration with these values (the shared configuration is [Feature_ onboarding-fn.run.xml](../../.run/Feature_%20onboarding-fn.run.xml)):

| Field | Value |
| --- | --- |
| Feature file | `apps/onboarding-functions/src/test/resources/features/onboarding-fn.feature` |
| Main class | `it.pagopa.selfcare.onboarding.steps.OnboardingFunctionStep` |
| Module | `onboarding-functions` |
| Working directory | module directory (`apps/onboarding-functions`) |
| Program arguments | `--plugin teamcity` (optional) |

Run it only after the `onboarding-function` container is ready. The test profile reads the local test properties, fixtures and certificates already versioned under `src/test/resources`; do not replace them with application credentials, connection strings, API keys, or environment-specific values.

Stop and remove the stack when finished:

```shell
docker compose -f apps/onboarding-functions/src/test/resources/docker-compose.yml down
```

## Deploy

### Configuration Properties

Before deploy you must set these properties as environment variables.


| **Property**                                       | **Environment Variable**     | **Default** | **Required** |
|----------------------------------------------------|------------------------------|-------------|:------------:|
| quarkus.azure-functions.app-name<br/>              | AZURE_APP_NAME               |             |      no      |
| quarkus.azure-functions.subscription-id<br/>       | AZURE_SUBSCRIPTION_ID        |             |      no      |
| quarkus.azure-functions.resource-group<br/>        | AZURE_RESOURCE_GROUP         |             |      no      |
| quarkus.azure-functions.app-insights-key<br/>      | AZURE_APP_INSIGHTS_KEY       |             |      no      |
| quarkus.azure-functions.app-service-plan-name<br/> | AZURE_APP_SERVICE_PLAN_NAME  |             |      no      |


## Related Guides

- Azure Functions ([guide](https://quarkus.io/guides/azure-functions)): Write Microsoft Azure functions
