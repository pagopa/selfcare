# BUSINESS_PROCESSES_WORKFLOW — Implementation status

**The code is in place and switched off.** `onboarding-functions` still runs every workflow:
the worker is deployed paused and no onboarding is assigned to it. The next step is the
[pilot](MIGRATION.md#3-move-the-runtime-in-waves), after the checks listed at the end.

## Where to find it

| Part of the design | Implementation |
|---|---|
| Definition format, validation, step catalogue, Java plans | [selfcare-workflow-sdk](../../libs/selfcare-workflow-sdk.md) |
| Activities, shared by the two engines | [selfcare-onboarding-activities](../../libs/selfcare-onboarding-activities.md) |
| Publication of the definitions, binding to products | [product](../../apps/product.md): `/workflow-definitions` and `/product/{productId}/workflow-bindings/{workflowType}` |
| Assignment of new onboardings, commands, decisions on incidents | [onboarding-ms](../../apps/onboarding-ms.md) |
| Claiming, steps, commit, recovery, aggregates | [onboarding-worker](../../apps/onboarding-worker.md) |
| Collections, container app, alerts | `infra/resources/{onboarding-ms,product,onboarding-worker}`, `_modules/onboarding_worker` |

Two switches control the rollout: `ONBOARDING_WORKER_ENABLED` with `ONBOARDING_WORKER_ASSIGNMENTS`
in `onboarding-ms` decide which **new** onboardings go to the worker; `ONBOARDING_WORKER_PAUSED`
stops the worker.

## Findings of the design review

| Finding | Status |
|---|---|
| R1, R3, R4, R5, R12 | Fixed in the code that runs today. Deletion stays on the Function for both engines. |
| R2 | After a rejection the worker sends the email and does not write the onboarding again. |
| R6, R10, R11 | Followed: no broker, no Terraform lock in PNPG, 16 definitions. |
| R7 | The worker opens an incident for every failure that it cannot overcome. The Function is unchanged. |
| R8 | The pilot assignment, `PNPG:prod-pn-pg:USERS_PG`, is configured and disabled. A caller waits for at most 50 seconds, below the timeout of the HTTP clients. |
| R9 | Partly fixed. The worker does not log the payloads, but the shared activities still log the address of each email and the message of some errors, like the Function. |

One more defect was found: `onboarding-functions` did not record `FAILED`. The status was written
after the tenant context had been closed, so the write failed and hid the original error. It has
been so since the Function serves more than one tenant, and is fixed.

## Differences from the design

| Topic | What was done | Why |
|---|---|---|
| Stale reads | A command that does not match the onboarding is checked again after ten seconds, and only then closed as `SUPERSEDED`. | Cosmos DB is read with session consistency: a worker can see the onboarding as it was before the command. |
| Resume | It also renews `pendingCommand.recordedAt`. The incident keeps the previous value, which every write about it checks. | A late failure, or the decision of a second operator, could undo the resume. |
| Incident API | It is in `onboarding-ms`, not in the worker. | The worker has no HTTP API. |
| Closing an incident | The execution becomes `SUPERSEDED` with reason `CLOSED_BY_OPERATOR`; the revision increases. | It is the same end as a command replaced by another. |
| HTTP statuses | `onboarding-ms` keeps `200` and `204`, also when the work continues after the wait. | `202` would be a change for the existing callers. |
| Deployment | One worker for each environment, in the AR stacks, serves both tenants. | It follows the other services. Service tokens come from the internal listener of `auth`, so the access to the token proxies does not change. |
| Emails sent by `user-ms` | A refused email raises an alert and is not repeated. The workflow continues. | It is the outcome of today, but no longer silent. An incident would stop onboardings that now complete. |
| Pause | `ONBOARDING_WORKER_PAUSED` stops the whole worker, not a single cohort. | The pilot is the only cohort. Decide before adding others. |
| Validation | Some [rules](WORKFLOW_DEFINITIONS.md#validation-before-publication) were added. | They stop definitions that would skip a decision. |

## Evidence

| Check | How |
|---|---|
| Same activities, order and next status as today | `WorkflowPlansEquivalenceTest`: the real orchestrator, for every workflow type, status and signing step |
| Same service calls in each step | `WorkflowFamiliesTest`: the 16 types from the first command to `COMPLETED`, with the plan in the code and with the published definition |
| Two workers, crashes, lost leases, uncertain emails, rejection during a step, other tenant | `ExecutionRunnerTest`, `WorkerLoopTest`, `AttemptExecutorTest` on MongoDB |
| Aggregates: batches, restart, failed or skipped child | `AggregateActivitiesTest` |
| Process stopped before the enqueue or during an upload | `RecoveryScanTest` |
| Decisions of the operators | `WorkflowExecutionMongoTest` in `onboarding-ms` |
| Function and `onboarding-ms` after the changes | Their Cucumber suites: 42 and 105 scenarios |

The orchestration scenarios of the Function were also run once by hand on the worker. `product` and
`document-ms` were built from this repository, `institution-ms` and `user-ms` came from their
published images. A small adapter recorded the commands in place of the HTTP trigger. All 34 passed,
with the plans in the code and with the definitions published on `product`. At the end the databases
had the same onboardings, institutions, users, delegations and notifications as after a run of the
Function: only the checksums of the PDFs changed, as they do between two runs of the same engine.

The pilot was run in the same way with the real `onboarding-ms`: a request for a new manager, the end
of the wait while the work goes on, an incident caused by a missing product, the access checks and the
resume by an operator.

## Before the pilot

- **Cosmos DB.** Everything was tested on MongoDB only. Check claims, conditional updates and
  indexes on a real account, and measure the cost of polling.
- **Durable Task SDK.** The [test of the alternative](ENGINE_COMPARISON.md#test-before-building-the-worker)
  was not done: the worker was built directly.
- **Acceptance scenarios in CI.** Make the comparison above repeatable, before the first wave.
- **Baseline and load test** of the [migration plan](MIGRATION.md#2-prepare-and-prove-compatibility).
- **Release of the fixes** to the Function, before any assignment.
- **Access for the operators.** The APIs for definitions and incidents are not published in APIM,
  and by default need the role `SUPPORT`. Decide how operators reach them and which roles they use.
  As in the other support operations, the token of an operator is not bound to a tenant: the
  `X-Tenant-Id` header chooses it.
- **Database access.** The worker uses the same connection string as the other onboarding services:
  whoever has it can change the executions. Evaluate a dedicated database role.
- **Alerts.** They cover incidents, commands not applied, optional steps, aggregates and notifications
  that failed, age of the queue and a silent worker. Nothing warns when a binding changes: read its
  history.
- **Logs of the shared activities.** Remove addresses and error messages before the first workflow
  that sends emails. `USERS_PG` does not send any.
- **Retention.** Closed executions are never deleted. Decide how long to keep them, and never delete
  one with an open incident.

Notifications, deletion, contract update campaigns and support endpoints stay on the Function App:
see [retirement](ARCHITECTURE.md#rollout-and-function-app-retirement).
