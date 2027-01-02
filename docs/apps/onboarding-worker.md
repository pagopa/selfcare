# onboarding-worker

> Worker that runs the asynchronous onboarding workflows assigned to it, from a queue on MongoDB. It is meant to replace the Durable Functions orchestration of [onboarding-functions](onboarding-functions.md).

| | |
|---|---|
| Path | `apps/onboarding-worker` |
| Stack | Quarkus 3.5.1 (the version of [selfcare-onboarding-activities](../libs/selfcare-onboarding-activities.md)), Java 17, blocking |
| Type | Queue worker (no business REST API) |
| Tenants | Both: a single deployment (AR stacks) polls AR and PNPG |
| Infra | `infra/resources/onboarding-worker/` (`dev-ar`, `uat-ar`, `prod-ar`), module `infra/resources/_modules/onboarding_worker` |

Status: deployed paused (`ONBOARDING_WORKER_PAUSED=true`) and without assignments. `onboarding-functions` still runs every workflow. The rollout is described in the [migration plan](../specs/business-processes-workflow/MIGRATION.md).

## Responsibilities

- Claim the executions that [onboarding-ms](onboarding-ms.md) adds to `workflowExecutions`, with a lease, and run their steps one at a time: documents, emails, institutions, users, delegations.
- Write the new status only when the onboarding still has the same command and revision.
- Retry temporary failures and open an incident when it cannot go on. Never repeat an email with an unknown outcome.
- Start the onboardings of the aggregates in batches and wait for them.
- Complete what a stopped process left halfway (`recovery/RecoveryScan`).

It does not publish notifications, delete onboardings or run campaigns: these stay on `onboarding-functions`.

## Architecture

Package root: `apps/onboarding-worker/src/main/java/it/pagopa/selfcare/onboarding/worker/`.

| Package | Content |
|---|---|
| `engine` | `WorkerLoop` (polling, one tenant in turn), `ExecutionRunner` (one execution from its claim to its commit), `AttemptExecutor` (timeout and lease of each step), `FailureKind`, `WorkflowEvents` (log events) |
| `execution` | `ExecutionStore` (queue, leases, history), `OnboardingStore` (conditional writes on the onboardings) |
| `plan` | `PlanProvider` (definitions of [product](product.md) or Java plans), `TransitionSelector` |
| `activity` | One handler for each step of the catalogue, on top of the shared activities |
| `recovery` | Missing executions, unconfirmed uploads, incidents not yet reported |

```mermaid
sequenceDiagram
  participant MS as onboarding-ms
  participant DB as Mongo selcOnboarding
  participant W as onboarding-worker
  participant S as document-ms, institution-ms, user-ms, SMTP
  MS->>DB: change + pendingCommand on onboardings
  MS->>DB: execution on workflowExecutions
  W->>DB: claim with a lease
  W->>S: run the steps, saving each result
  W->>DB: new status, if the command is still pending
  Note over W,DB: incident + FAILED when it cannot continue
  MS->>DB: decision of an operator: resume, confirm or close
```

## API

No application endpoints, not published in APIM: only `/q/health`. Operators read the executions and decide on the incidents with `/v1/workflow-executions` of [onboarding-ms](onboarding-ms.md).

## Data and messaging

| Resource | Details |
|---|---|
| `selcOnboarding.workflowExecutions` | One document for each command: status, lease, plan, steps, history of the attempts, incident, decisions of the operators. Created by the `onboarding-ms` stacks |
| `selcOnboarding.onboardings` | Conditional, field-level updates only |
| Blob storage | Email templates and contracts, binding `contracts` of each tenant |

`onboarding-cdc` sees the result as any other change on `onboardings`.

## Integrations

[document-ms](document-ms.md), [institution-ms](institution-ms.md), [user-ms](user-ms.md), [registry-proxy](registry-proxy.md), [product](product.md), PDV and SMTP, through [selfcare-onboarding-activities](../libs/selfcare-onboarding-activities.md). Service tokens come from the internal listener of [auth](auth.md), which runs in the same Container Apps environment and issues the tokens of both tenants.

## Configuration

See the [README](../../apps/onboarding-worker/README.md#configuration). The settings of the shared activities must be the same as in `onboarding-functions/<env>-ar` while both run the workflows.

## Build, run and test

```bash
mvn --projects :onboarding-worker --also-make verify   # needs Docker (Testcontainers MongoDB)
```

- `WorkflowFamiliesTest` runs the 16 workflow types to the end and checks the calls of each step.
- `WorkflowPlansEquivalenceTest` in `onboarding-functions` compares the plans with the real orchestrator.

## Deployment

- Container App `selc-<env>-onboarding-worker`, image `selfcare-onboarding-worker`, fixed number of replicas.
- PR checks: `pr_onboarding_worker.yml`, `pr_onboarding_infra_worker.yml`.
- Release: `trigger_release_onboarding.yml`, after `onboarding-ms`, whose stacks create the collections.
- Alerts on incidents, age of the queue and silence of the worker (`_modules/onboarding_worker/alerts.tf`).

## References

- [Design](../specs/business-processes-workflow/ARCHITECTURE.md), [security](../specs/business-processes-workflow/SECURITY.md), [migration](../specs/business-processes-workflow/MIGRATION.md)
- [selfcare-workflow-sdk](../libs/selfcare-workflow-sdk.md): definitions, plans and contract between the services
