# BUSINESS_PROCESSES_WORKFLOW — Migration strategy

**Status: proposed rollout plan, not started.** The switches described here are
[available](IMPLEMENTATION.md) and off; there is no tool for the assisted handover. This plan
implements [SELC-4.1–4.4](REQUIREMENTS.md) and the [target architecture](ARCHITECTURE.md)
under the [security rules](SECURITY.md).

Change **where a transition runs** before changing **how its activities are defined**.
First reproduce the [16 current workflows](CURRENT_WORKFLOWS.md) on the Quarkus worker
using Java plans. Then replace those plans with equivalent published definitions.
Retiring the Function App is a separate decision: it also serves callers outside the workflow.

## 1. Establish ownership before routing traffic

The unit of migration is an **onboarding**, not an HTTP request or Durable instance.
An onboarding can outlive many instances, including periods with no active instance.

| Record at the time of an operation | Routing decision |
|---|---|
| Existing record without an engine marker | Treat it as Durable-owned. Do not backfill records just to set a default. |
| New onboarding | After final workflow selection, resolve the rollout policy for environment, tenant, product and workflow type. Persist the assignment with the initial record, even in `REQUESTING`. |
| Existing `DURABLE` assignment | Continue through the existing Function until closure or an approved handover. |
| Existing `WORKER` assignment | Use the pinned plan source (`JAVA` or `DECLARATIVE`), ID and version. Never recompute them from today's rollout policy. |
| Unknown marker, inconsistent tenant or missing pinned plan | Stop and alert. Do not try the other engine. |
| Child of a running aggregation | Keep the parent's engine and compatible plan generation. Pin the child's own `CONFIRMATION_AGGREGATE` plan, not the parent's activity list. |

Both entry points must enforce ownership **before effects**. Guard direct Function starts,
worker claims, retries, approval, rejection, document completion, signatures and child
creation. A timeout or failed call does not transfer ownership.

Two operations do not follow the engine stored on the onboarding:

- **Deletion** runs in a [separate Function orchestration][institution], whatever ran the
  onboarding. Give it one owner per environment. Keep it on the Function until its handler
  has moved, then switch the whole operation. Record it as an explicit exception in the
  ownership checks so that they do not block cleanup of worker-owned onboardings.
- **Override and rejection of related onboardings** can reach records owned by the other
  engine. Both engines must use the [shared operation](ARCHITECTURE.md#effects-on-other-onboardings).

The existing [`onboarding.orchestration.enabled` switch][client] skips the orchestration
call when disabled. It is **not** a routing switch. Add independent controls for new
assignments and for pausing worker execution in a selected cohort. Persist decisions so
that a configuration refresh or a new replica cannot reroute existing work.

## 2. Prepare and prove compatibility

| Stage | Action | Exit evidence |
|---|---|---|
| Baseline | Inventory active, waiting, failed and terminal onboardings by tenant and workflow, including any record of type `USERS_IMPORT`, which has no executor, and any `INCREMENT_REGISTRATION_AGGREGATOR` in `REQUEST`, which the [new definition](WORKFLOW_DEFINITIONS.md#differences-from-the-current-code) does not cover. Capture Durable instances, pending child batches, callers, timeouts and current operational metrics. | Per-cohort counts, caller owners, observation window and agreed thresholds for latency, failures, queue age and recovery time. |
| Confirm the engine | Run the [time-boxed test](ENGINE_COMPARISON.md#test-before-building-the-worker) of the Durable Task SDK on `USERS_PG`. | Recorded choice between the SDK and the own worker. If the SDK is chosen, revise claiming, checkpoints and retries before continuing. |
| Fix legacy writes | Release the [changes to the current code](DESIGN_REVIEW.md#changes-needed-in-the-current-code) required before the pilot: conditional status writes, and tenant checks with cancellation of pending work in override and reject operations. | A legacy transition cannot reopen a closed onboarding or change another tenant's data. Existing workflows behave as before. |
| Expand storage and infrastructure | Add optional ownership fields, the `workflowExecutions` collection and its indexes, worker identity, recovery scan, metrics and alerts. In PNPG, grant the resource lock role first or create the collection without a Terraform lock. Keep worker assignment off. | Existing readers tolerate new fields; every writer preserves them. Recovery works without new traffic and after a restart. |
| Deploy compatible code | Deploy legacy ownership checks, worker and routing-aware callers before enabling any cohort. Preserve replay compatibility for in-flight Durable histories. | No old writer or caller can bypass routing. Both engines reject work owned by the other. A rollback-compatible release is available. |
| Compare behavior | Use sanitized fixtures and test doubles to compare ordered activities, outputs, status changes, skipped steps and failure handling. In production, shadow only side-effect-free plan selection. | Every expected difference is reviewed. No shadow emails, signatures, database writes, notifications or real child creation. |
| Rehearse failure and rollback | Stop `onboarding-ms` before enqueueing, crash between a remote effect and its checkpoint, let two workers compete for a command, stop the worker repeatedly on the same step, resume an incident and roll back with a command outstanding. Complete an onboarding on one engine while the other runs a related one. | The [acceptance criteria](REQUIREMENTS.md) pass without lost work, duplicate effects or cross-tenant access. |
| Measure polling | Run a load test with the expected peak, including the largest aggregation. | Waiting time and Cosmos DB cost are within the agreed limits, or the [Service Bus decision](DESIGN_REVIEW.md#when-to-add-service-bus) is reopened. |

Run the sequence in DEV, then UAT, then PROD with manual approval. Start with one
explicitly selected tenant/product pair. Expand one dimension at a time and verify `AR`
and `PNPG` independently, including their different storage and notification policies.

## 3. Move the runtime in waves

Each wave applies only to **new** onboardings. Use a small allowlist before broadening
traffic. Keep the Java plan fixed throughout each comparison.

| Wave | Workflow types | Specific release gate |
|---|---|---|
| 1. Pilot | `USERS_PG` | PNPG only. Verify direct `PENDING` entry, repeated user creation and the bounded wait, including its expiry. Confirm that deletion still works. |
| 2. Other user and contract operations | `USERS`, `USERS_EA`, `CONTRACT_UPDATE` | Complete request and signature as separate commands. Verify token creation, email recovery, reference lookup without a new admission check, all-child success for delegated users, contract activation, override of requests on the other engine and flag clearing. |
| 3. Institution onboarding | `CONTRACT_REGISTRATION`, `CONFIRMATION`, `IMPORT` | Verify institution ID propagation, test products, PG entry, imported document availability and optional mail. Keep redirects to increment on their resolved workflow's route. |
| 4. Human approval | `FOR_APPROVE`, `FOR_APPROVE_PT`, `FOR_APPROVE_GPU` | Replace the whole-document expiry update first. Verify missing approver, rejection, PT completion without `PENDING`, and GPU attachments. For GPU, confirm that the approval request is sent even if an attachment fails, and that the added wait is acceptable. |
| 5. Multiple signatures | `CONTRACT_WITH_COUNTERSIGNATURE` | Test every outcome of the signing decision. Distinguish two valid signatures in the same status from redelivery of the first. Check the next managing institution and recipient. |
| 6. Aggregations | `CONFIRMATION_AGGREGATE`, `CONTRACT_REGISTRATION_AGGREGATOR`, `CONFIRMATION_AGGREGATOR`, `IMPORT_AGGREGATION`, `INCREMENT_REGISTRATION_AGGREGATOR` | Deploy child support, stable child IDs and delegation lookup first. For the increment, test a product without a parent and with new users ([R12](DESIGN_REVIEW.md#should-change-before-rollout)). Exercise delegation checks, batch limits, partial failure, restart and parent completion before routing parents. |

**Promotion decision.** Compare the cohort with its baseline over the agreed window.
Require representative completed cases, not just successful starts. Track oldest pending
command, transition latency, retries, open incidents, stuck leases, child outcomes and CDC
notification counts. Reconcile accepted commands against completed, failed and outstanding
executions. Investigate every unexplained gap. Stop expansion immediately for an ownership
conflict, missing approval, tenant mismatch, lost command or duplicate business effect.
Do not promote a low-volume cohort solely because no errors were observed.

## 4. Switch the plan source separately

1. Once worker behavior is stable, publish the
   [16 definitions](WORKFLOW_DEFINITIONS.md#the-16-definitions) equivalent to the Java plans.
   Validate every version against the handler catalog supported by all running revisions.
2. Compare both providers on identical inputs, including self-transitions, conditional
   email, rejection and direct `PENDING` entry. Only the assigned provider executes.
3. Pin the declarative version for new `USERS_PG` onboardings in the pilot cohort, then
   for `USERS`, the first case with two transitions. Repeat the wave gates above. Keep Java
   plans available for onboardings that still reference them.
4. Only after parity is established, introduce a behavior change such as
   [approval with a receipt](ADDING_A_WORKFLOW.md) in a separate release.

## 5. Handle in-flight onboardings

**Default: let legacy work finish.** Do not copy Durable history into worker checkpoints
or infer completed activities from the public status alone.

| Situation | Action |
|---|---|
| Running instance, scheduled retry, attachment generation or active batch | Drain on Durable. Do not transfer a partially executed transition or split a parent and its children. |
| Waiting in `REQUESTING`, `TOBEVALIDATED`, `PENDING` or `PENDING_IN_REVIEW` | Keep the legacy owner for the next action. Verify the actual wait condition: `PENDING` can also mean work is about to start. |
| `FAILED`, uncertain mail delivery or incomplete external operation | Reconcile on the owning engine. A failed instance does not prove the absence of side effects. |
| Terminal onboarding | Leave it untouched. Retain required audit history and resolve outstanding notifications or support operations separately. |

If a long-lived wait blocks retirement, an **assisted handover** is an exception requiring
explicit approval, not a bulk status update:

1. Block new operations for the selected onboarding across all callers and support paths.
   Wait for any in-flight request, retry, timer or child to finish. Abort if quiescence
   cannot be established.
2. Reconcile the last completed transition, document/signing step, approval evidence,
   external effects and next legal event. Verify the target plan has an equivalent boundary.
3. Record an audited transfer ID and expected source revision. Use a conditional ownership
   update that checks the old owner, revision and absence of pending work. Preserve domain
   status and pin the target version. Do not replay the last event or synthesize a signature.
4. Verify both routing paths, then unblock the next legitimate event. If interrupted,
   keep the onboarding paused until the stored owner and transfer record agree.

Before any transfer, address [CDC filtering][cdc]: technical changes can match registry
indexing or notification filters even when status is unchanged. Prove that a transfer
cannot emit unintended events; otherwise keep draining on Durable.

## 6. Roll back without replaying business effects

| Failure | Immediate action | Recovery |
|---|---|---|
| Worker regression | Stop new worker assignments for the cohort. Pause affected work if continued execution is unsafe. | Restore a compatible worker revision, reconcile outstanding steps and resume from checkpoints. Never send worker-owned records to Durable. |
| Invalid definition or binding | Restore the previous binding for new onboardings. Pause affected versions if necessary. | Retain pinned versions. Publish a corrected version; any transfer of existing work requires a reviewed handover. |
| Worker unavailable or growing backlog | Stop expansion. Pending commands stay in the database; monitor their age. | Restore the worker, let the recovery scan enqueue missing executions and reconcile command IDs before resuming rollout. Do not issue an HTTP fallback to the Function. |
| Legacy endpoint migration fails | Restore the previous route only while its backend is available and compatible. | Reconcile uncertain calls before retrying. Preserve the original correlation and ownership. |

Example: onboarding A starts on Durable, B starts during the worker pilot, then new
assignments revert to Durable. A and the next onboarding C use Durable; B's later signature
still goes to the worker. A rollback that sends B to Durable is not safe.

## 7. Retire the Function App

The [architecture inventory](ARCHITECTURE.md#rollout-and-function-app-retirement) lists the
remaining responsibilities. For each environment, require evidence for every item:

- No unresolved legacy assignments, running instances, delayed retries, children or
  pending reconciliations. Zero running instances alone is not enough.
- [onboarding-ms][client] no longer calls the legacy start or deletion endpoints.
  [onboarding-bff][bff] has moved `checkOrganization`. `onboarding-cdc` has moved
  notification delivery without losing stream checkpoints or double-publishing events.
- [APIM policies][apim] for acknowledgments, support notifications and counts point to
  tested replacements. Direct attachment, campaign, support and scheduled callers have
  migrated or been explicitly retired. Status links issued to callers have been handled.
- Observe no unexplained legacy traffic for a window covering known scheduled callers.
  Disable routing before removing resources. Retain a tested restoration path during
  this observation period.
- After sign-off, retire Durable purge timers and preserve required history under the
  approved retention policy. Remove obsolete Function-specific permissions, keys, routes,
  release automation and infrastructure. Do not remove shared storage or unrelated consumers.

After teardown, the rollback target is a compatible worker release, not the removed
Function App. Keep monitoring execution recovery and downstream notification volume.

[institution]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/functions/InstitutionFunctions.java
[client]: ../../../apps/onboarding-ms/src/main/java/it/pagopa/selfcare/onboarding/service/impl/OrchestrationServiceDefault.java
[cdc]: ../../../apps/onboarding-cdc/src/main/java/it/pagopa/selfcare/onboarding/event/OnboardingCdcService.java
[bff]: ../../../apps/onboarding-bff/connector/rest/src/main/java/it/pagopa/selfcare/onboarding/connector/OnboardingFunctionsConnectorImpl.java
[apim]: ../../../infra/resources/_modules/apim_external_api/apim.tf
