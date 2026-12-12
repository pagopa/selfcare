---
name: onboarding-debug
description: "Investigate a Selfcare onboarding that is stuck, FAILED or returns errors (401/404/500). Use when given an onboardingId, taxCode, institutionId, an error message or an alert about onboarding-ms, onboarding-functions, onboarding-bff or onboarding-cdc; traces the flow across API, Durable orchestration, logs (KQL) and data. TRIGGER WORDS: onboarding FAILED, onboarding bloccato, StartOnboardingOrchestration, orchestration error, onboarding log, analizza onboarding."
---

# Onboarding Debug

Read-only investigation. Never write to Mongo, never retrigger orchestrations or
resend notifications without explicit user confirmation. Never print secrets or
connection strings.

## 0. Gather context

Ask only for what is missing: environment (`dev`/`uat`/`prod`), tenant (`AR` or `PNPG`),
and the starting key (onboardingId, taxCode, institutionId, error text, time window).
Prefix for resources is `selc-<d|u|p>` (PNPG resources add `pnpg`).
Read `docs/apps/onboarding-functions.md` and `docs/apps/onboarding-ms.md` when the flow is unclear.

## 1. Flow to keep in mind

`onboarding-bff` / APIM -> `onboarding-ms` (`/v1/onboarding`, persists in Mongo `selcOnboarding`,
collections `onboardings` and `tokens`) -> HTTP `StartOnboardingOrchestration?onboardingId=`
on `onboarding-functions` (Durable `Onboardings` orchestration, one `WorkflowExecutor` per
workflow type) -> activities call institution-ms, user-ms, document-ms, product, registry-proxy,
mail, contract blob storage -> status update -> `onboarding-cdc` change stream -> `Notification`
function -> Event Hub + webhook.

Statuses: `REQUESTING, REQUEST, TOBEVALIDATED, PENDING, PENDING_IN_REVIEW, COMPLETED, FAILED,
REJECTED, DELETED, OVERRIDDEN`.

## 2. Classify the symptom

| Symptom | First suspects |
|---|---|
| 400 on a function | missing/unsupported `X-Tenant-Id` |
| 401 on a function or API | JWT invalid, `tenant_id` claim mismatch, service-token rules (`iss=PAGOPA`, audience) |
| 403 on `Notification` | `SERVICE_TOKEN_ENFORCE` with a non-service token |
| "Conflicting tenant context" | onboarding `tenantId` differs from the orchestration tenant |
| Stuck in `REQUEST`/`PENDING` | orchestration never started or failed in an activity |
| `FAILED` | activity exception after retries (`RETRY_MAX_ATTEMPTS`) |
| 404 on contract | blob path/tenant storage, token not saved |
| No notification | onboarding-cdc or `Notification` function failure |

## 3. Logs (KQL)

Use the Azure MCP server (read-only) or `az monitor log-analytics query`. Log Analytics
workspaces: `selc-d-law`, `selc-u-law`, `selc-p-law` (prod resource group `selc-p-monitor-rg`;
confirm dev/uat with `az monitor log-analytics workspace list --subscription <DEV|UAT|PROD>-SelfCare`).
Subscriptions: `DEV-SelfCare`, `UAT-SelfCare`, `PROD-SelfCare`.
Functions apps: `selc-<env>-onboarding-fn` (AR), `selc-<env>-pnpg-onboarding-fn` (PNPG; resource
group `selc-p-pnpg-onboarding-fn-rg` in prod, App Insights component with the same name). In prod
PNPG logs go to the same workspace `selc-p-law`: separate the tenants with `AppRoleName`
(`...pnpg-onboarding-fn`) or the cloud role, not by workspace.

Start narrow (time window + id) and widen:

```kusto
union AppTraces, AppExceptions
| where TimeGenerated > ago(2h)
| where Message has "<onboardingId>" or OuterMessage has "<onboardingId>"
| project TimeGenerated, AppRoleName, SeverityLevel, Message, OuterMessage, OperationId
| order by TimeGenerated asc
```

Then follow the `OperationId` of the failing line across roles:

```kusto
union AppTraces, AppExceptions, AppRequests, AppDependencies
| where OperationId == "<operationId>"
| order by TimeGenerated asc
```

For error rate or alerts, group `AppRequests` by `Name`, `ResultCode` and `bin(TimeGenerated, 5m)`.
Check `AppRoleName` values in the results instead of assuming them.

## 4. Data

Use the read-only Mongo MCP servers when available: `mongo-dev`, `mongo-uat`, `mongo-prod` (AR) and
`mongo-pnpg-dev`, `mongo-pnpg-uat`, `mongo-pnpg-prod` (PNPG); pick the one matching environment
and tenant, and only run find/aggregate reads. Call every tool with `connectionId: "preconfigured"`
(the connection already configured for that server). `ENOTFOUND ...mongo.cosmos.azure.com` means
the VPN of that environment is not connected: tell the user instead of retrying. If the servers
are not configured, fall back to Compass
with a connection string supplied by the user (never ask them to paste it in chat; read it from
an env var if they have one). Database `selcOnboarding`, collection `onboardings`:
check `status`, `workflowType`, `tenantId`, `productId`, `institution.taxCode`, `createdAt`,
`updatedAt`, `activatedAt`, `deletedAt`, plus matching `tokens` by `onboardingId`.
Give the user the filter to run, e.g. `{ "_id": ObjectId("<id>") }` or `{ "institution.taxCode": "<cf>" }`.

## 5. Report

Return: timeline (timestamps, component), the failing step and error, probable root cause with
the evidence (log line or field), and the safe next action (e.g. retrigger
`StartOnboardingOrchestration` for that id, fix data, code change). State clearly what is
confirmed and what is a hypothesis. Do not execute the remediation without confirmation.
