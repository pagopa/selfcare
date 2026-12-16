# Contracts CRM MS

Quarkus microservice that builds the **PSP contract delegations** for the CRM and publishes them
on the `SC-ContractsCRMDelegations` topic (Jira SELC-9603).

It receives the `SC-Delegations` notifications delivered by the SelfCare webhook (`apps/webhook`)
and handles only delegations of type `MEMBERSHIP` and `RECIPIENT`; other types are
acknowledged with `204 No Content`.

## Flow

For each PSP delegation (`from` = delegating PSP, `to` = delegated PSP):

1. reads from onboarding-ms (`GET /v1/onboarding`, status `COMPLETED`) the onboarding of `from`
   and, for non-deletion events, of `to` for the delegation product, taking
   `institution.paymentServiceProvider.contractId`
   (the most recent onboarding with a contract id is used);
2. looks for the contract delegation by `productId` + `contractId` (contract of `from`) in the
   `contractDelegations` collection of the `selcContractsCrm` database and creates it if missing;
3. sets `membership` (`MEMBERSHIP`) or `recipient` (`RECIPIENT`) with the `to`
   institution and contract, the delegation date and status. A `DELETE` or `DELETED` event
   clears the destination institution and contract IDs but retains the `DELETED` status and
   event date. Events older than the stored date are ignored;
4. only when `contract.id`, `membership.id` and `recipient.id` are all non-blank, sends the contract delegation to the
   `SC-ContractsCRMDelegations` Event Hub topic and forwards the API payload to the webhook
   (`POST /webhooks/notify`, same topic, tenant `AR`). Deletions are stored but not published.

Stored document:

```json
{
  "_id": "uuid",
  "productId": "prod-pagopa",
  "contractId": "...",
  "contract":   { "institutionId": "...", "id": "...", "date": "...", "status": "ACTIVE" },
  "membership": { "institutionId": "...", "id": "...", "date": "...", "status": "ACTIVE" },
  "recipient":  { "date": "...", "status": "DELETED" },
  "createdAt": "...",
  "updatedAt": "..."
}
```

The top-level `contractId` mirrors `contract.id` for the unique Cosmos DB index. The HTTP
response and webhook payload retain the nested `contract.id`. If the collection
already contains documents, backfill `contractId` from `contract.id` and check for duplicate
`(productId, contractId)` pairs before deploying this schema and application change.

The Event Hubs message follows the [queue data model](https://pagopa.atlassian.net/wiki/spaces/DLTE/pages/3339223120/Modello+dati+contracts_crm+coda):
`eventId` (a new UUID per publication), `institutionId` (the delegating PSP),
`productId`, `contractId`, `membership_id`, `recipient_id` and `updatedAt` (UTC).

Errors are returned as `application/problem+json` so that the webhook can retry them:
`404` when an onboarding with PSP contract is not found, `500` when the Event Hub publication
fails. Failures of the webhook forwarding are only logged.

## Endpoints

| Method | Path                              | Description                                   |
|--------|-----------------------------------|-----------------------------------------------|
| `POST` | `/v1/delegations/notify`          | Receives an `SC-Delegations` webhook delivery |
| `GET`  | `/q/health/{live,ready,started}`  | Health probes                                 |

The endpoint requires the JWT signed by the webhook (issuer `PAGOPA`, audience
`selfcare-webhook`). Register the webhook subscription for the PSP product (e.g. `prod-pagopa`)
with `POST /webhooks` on webhook-ms:

```json
{
  "tenantId": "AR",
  "productId": "prod-pagopa",
  "url": "https://selc-<env_short>-contracts-crm-ms-ca.<container-app-environment-domain>/v1/delegations/notify",
  "httpMethod": "POST",
  "topics": ["SC-Delegations"]
}
```

## Configuration

| Variable                                                  | Description                                                  |
|-----------------------------------------------------------|--------------------------------------------------------------|
| `MONGODB_CONNECTION_STRING`, `MONGODB_DATABASE_NAME`      | MongoDB connection (database `selcContractsCrm`)              |
| `JWT_PUBLIC_KEY`                                          | Public key used to verify the webhook JWT                    |
| `M2M_TOKEN_ENDPOINT`                                     | Required URL of auth's internal `/token/service` listener    |
| `M2M_ALLOW_INSECURE_HTTP`                                | Explicit HTTP opt-in (default `false`, enabled in current CAE deployments) |
| `ONBOARDING_URL`, `WEBHOOK_URL`                           | onboarding-ms and webhook-ms base URLs                       |
| `EVENT_HUB_BASE_PATH`, `EVENT_HUB_SC_CONTRACTS_CRM_DELEGATIONS_TOPIC` | Event Hub namespace and topic                    |
| `SHARED_ACCESS_KEY_NAME`, `EVENTHUB_SC_CONTRACTSCRMDELEGATIONS_SELFCARE_WO_KEY_LC` | SAS key used to publish            |
| `EVENTHUB_SENDER_MANAGED_IDENTITY_CLIENT_ID`              | Optional: publish with a managed identity instead of SAS     |
| `CONTRACTS_CRM_WEBHOOK_ENABLED`                           | Forward the contract delegations to the webhook (default `true`) |

Onboarding calls use `selfcare-sdk-m2m` to asynchronously acquire a session token
for `CONTRACTS_CRM_TENANT_ID` (default `AR`). The SDK caches tokens per tenant and
refreshes them before expiry; acquisition failures fail the call without a locally
signed fallback. The service no longer needs a JWT private key or signing key ID.
Incoming webhook JWT verification is unchanged.

## Deployment

Azure Container App in the AR Container App Environment, see
`infra/resources/contracts-crm-ms/<env>-ar`. It is not exposed through APIM: it is called by the
webhook from inside the virtual network. The Event Hub topic is defined in
`infra/core/<env>-ar/locals.tf`.

The M2M endpoint uses auth's CAE-only listener at
`http://selc-<env_short>-auth-ms-ca:8082/token/service`, matching the existing internal
callers. Auth must have token issuance enabled for AR and its technical IAM UID
configured. Do not expose this listener through APIM. HTTP requires explicit opt-in;
see the [M2M SDK guide](../../libs/selfcare-sdk-m2m/README.md) for transport and trust boundaries.

## Build & Run

```bash
# Build and test
mvn --projects :contracts-crm-ms --also-make clean package

# Dev mode
mvn -f apps/contracts-crm-ms/pom.xml quarkus:dev
```

### Cucumber integration tests

From the repository root, with Docker running:

```bash
mvn --projects :contracts-crm-ms --also-make test -Dtest=CucumberSuiteTest -Dsurefire.failIfNoSpecifiedTests=false
```

The suite calls the authenticated webhook endpoint, uses an isolated MongoDB container
and stubs Auth, onboarding, Event Hub REST and outbound webhook calls with WireMock.
It runs separately from unit tests. The HTML report is written to
`apps/contracts-crm-ms/target/cucumber-report/cucumber.html`.
