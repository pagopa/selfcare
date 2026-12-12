---
name: alert-triage
description: "Triage production alerts for Selfcare: Opex/latency alerts, App Insights Functions alerts, Cosmos DB 429/RU saturation, and Jira alerts received while on call (reperibilità). Use when the user reports alerts firing, asks what is happening in prod, whether to act or just monitor, or to open/close incidents. TRIGGER WORDS: alert, opex, appinsight, reperibilità, incident, 429, RU, p95, latenza, Sev1."
---

# Alert Triage

Reply in Italian. Investigation is read-only (Azure MCP / `az monitor log-analytics query`,
subscriptions `DEV-SelfCare`, `UAT-SelfCare`, `PROD-SelfCare`; prod workspace `selc-p-law`,
App Insights `selc-p-appinsights`, both in `selc-p-monitor-rg`). Any write action (ack, close,
create/delete incident, comment, rollback, restart) needs the user's explicit confirmation.

## 1. Read the alert precisely

Get the alert definition, not just the notification: rule name, query, threshold, window,
severity, firing times. Compare the description with the actual query (they can differ, e.g. a
description saying "<= 1 s" while the KQL uses 1.3 s) and say so.

## 2. Find the cause with data

- **Latency (Opex)**: p95/p99 per 5 min bucket of `AppRequests` for the operation, with sample
  counts per bucket (few samples make p95 noisy), result codes (4xx vs 5xx), then the slow
  dependencies (`AppDependencies`: Mongo/Cosmos, document-ms, product, registry-proxy) via
  `OperationId`.
- **Errors**: group `AppExceptions`/`AppTraces` by message and `AppRoleName`; separate client
  errors (validation 400s from bad input) from real failures.
- **Functions alerts**: check the Function App for the tenant (`selc-p-onboarding-fn` AR,
  `selc-p-pnpg-onboarding-fn` PNPG, RG `selc-p-pnpg-onboarding-fn-rg`; same workspace
  `selc-p-law`, tell them apart by `AppRoleName`) and Durable orchestration failures.
- **Cosmos "Provisioned Throughput Exceeded" / 429**: check normalized RU consumption by
  collection and partition, correlate with Mongo error 16500/429 in the Functions at the same
  minute, and with batch/aggregate workloads. Do not propose raising RU first: look at
  unindexed queries, whole-document replaces, orchestrator reads without retry, and
  concurrency spikes.
- Always re-check after the alert time: is traffic still flowing, did metrics recover? Say
  "non confermabile" when data stops before the end of the incident.

## 3. Answer the real question

State in order: what happened (with times in CET), impact (users/requests failed or just slow),
root cause confirmed vs hypothesis, and a clear recommendation: *monitor only*, *monitor +
targeted checks* (name them), or *act now* (rollback/restart/scale) with the evidence. Do not
recommend rollback or restart without evidence of an ongoing failure.

## 4. On-call with Jira alerts

1. List the open alerts (id, rule, team, status) and group the **identical ones**.
2. One incident per group of identical alerts, not one per alert.
3. If a **runbook** exists for the alert, follow it step by step and report each step.
4. If there is **no runbook**, open the incident describing what happened (timeline, rule,
   impact, previous occurrences) and do nothing else.
5. Before creating an incident, check where the team normally opens them and copy it: project,
   request type (e.g. "Report a system problem"), category "Incidents" and tags (e.g.
   `IO-AZURE` for App IO alerts). Look at a recent incident of the same team as the model.
   Alerts not owned by Selfcare (e.g. App IO) are reported to the user, not handled silently.
6. Check the rendering of the created description in Jira (headings, tables) and keep alert
   status and incident text consistent (closed alerts marked closed). Notes on alerts cannot be
   edited: add a new one instead.
7. Close or ack an alert only when the user asked for it and it is within their ownership;
   reference the incident key in the note.

## 5. Follow-up

Suggest prevention only after the cause is understood (indexes, retry with backoff and jitter on
429, moving reads into Durable activities, limiting orchestration concurrency, minimum request
count in latency alerts). Treat orchestrator changes as a rollout risk for in-flight
orchestrations. For Cosmos 429 use the read-only Mongo MCP (`mongo-prod` AR, `mongo-pnpg-prod`
PNPG) to inspect indexes and document sizes when needed. Offer to open a Jira ticket; do not
create it unasked. If asked, use the `jira-task-planner` skill (it asks sprint and assignee).
