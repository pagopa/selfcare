# BUSINESS_PROCESSES_WORKFLOW — Current workflows

**Current implementation**, not the [proposed engine](ARCHITECTURE.md).
The scope is the 16 `workflowType` cases in [OnboardingFunctions.onboardingsOrchestrator][fn].
Other orchestrations in the [Function App](../../apps/onboarding-functions.md) are not
additional onboarding types. The shared `WorkflowType` enum also contains `USERS_IMPORT`,
which has no executor: the orchestrator reports it as an unknown type.

## What advances an onboarding

1. [onboarding-ms][ms] selects the initial status. For flows subject to admission,
   [OnboardingAdmissionHelper][admission] obtains the type from `product`, even when the
   operation imposes it. For user and contract updates the [mapper][mapper] sets type and
   status directly. The workflow type alone does not determine the initial status.
2. When mandatory documents are required, the onboarding stays in `REQUESTING` without
   invoking the Function. Once the document check passes, `onboarding-ms` saves `REQUEST`
   and starts orchestration. Imports and some managed operations start in `PENDING`.
3. [OrchestrationServiceDefault][client] calls `StartOnboardingOrchestration` when enabled.
   The Function starts an `Onboardings` instance with the onboarding ID and tenant.
   Without `timeout` it returns an asynchronous status response. With `timeout` it waits
   for completion (`200`, or `500` for a failed instance) and returns `202` on timeout.
4. The orchestrator loads the onboarding in the tenant scope, selects an executor and runs
   **only the current status**. [WorkflowExecutor.execute][executor] returns an optional
   next status. `Optional.empty()` means “do not update status”, not “no side effects”.
   Approval, signed completion and rejection start new invocations rather than waking
   the same Durable instance.

```mermaid
sequenceDiagram
    participant MS as onboarding-ms
    participant FN as Onboardings
    participant DB as selcOnboarding
    MS->>DB: Save REQUEST (FOR_APPROVE)
    MS->>FN: Start instance 1
    FN->>DB: After approval request email, TOBEVALIDATED
    Note over MS,DB: No running instance waits for the human decision
    MS->>DB: Record approver
    MS->>FN: Start instance 2
    FN->>DB: After contract, token and emails, PENDING
    MS->>MS: Validate and store signed contract through document-ms
    MS->>FN: Start instance 3
    FN->>DB: After institution completion, COMPLETED
```

## Shared sequences

Bold labels below abbreviate ordered activity sequences, not new states or APIs.
See the [shared methods][executor] and [activity names][activities].

| Sequence | Activities in order |
|---|---|
| **Contract** | Build the contract, then save the token with the contract. |
| **Request** | **Contract**, then send the contract registration email. |
| **Notices** | Send a registration email to each user, then to the requester if `userMailUuid` is available. |
| **Institution** | Create or resolve the institution, pass `institutionId` to onboarding creation, store `activatedAt`. |
| **Test products** | For every `testEnvProductId`, schedule onboarding and user creation in parallel and wait for all tasks. |
| **Complete institution** | **Institution**, create users, **Test products**, completion email, `OVERRIDE_PENDING_ONBOARDINGS`. |
| **Complete aggregator** | **Institution**, process aggregates in batches, create aggregator users, completion email, `OVERRIDE_PENDING_ONBOARDINGS`. |

## Catalog of the 16 workflows

Columns describe what an executor does **if invoked** in that status. A dash means no
specific activity. Arrows show successful outcomes. Common rejection handling is described below.
The proposed [workflow definitions](WORKFLOW_DEFINITIONS.md#the-16-definitions) express each
row as JSON.

### Registration, approval and signatures

| `workflowType` | `REQUEST` | Later steps |
|---|---|---|
| `CONTRACT_REGISTRATION` | **Request**, **Notices** → `PENDING` | `PENDING`: **Complete institution** → `COMPLETED`. |
| `CONTRACT_WITH_COUNTERSIGNATURE` | **Request**, **Notices** → `PENDING` | `PENDING` and `PENDING_IN_REVIEW`: evaluate the signing step, notify the next managing institution or complete. See below. |
| `FOR_APPROVE` | Approval request email → `TOBEVALIDATED` | On approval: **Contract**, approved-registration email, update expiry, **Notices** → `PENDING`. Then **Complete institution** → `COMPLETED`. |
| `FOR_APPROVE_GPU` | Start attachment and token sub-orchestration without an explicit `await`, then approval request email → `TOBEVALIDATED` | Inherits subsequent steps from `FOR_APPROVE`. |
| `FOR_APPROVE_PT` | Registration request and registration approval emails → `TOBEVALIDATED` | On approval: **Complete institution** → `COMPLETED`, skipping `PENDING`. |
| `CONFIRMATION` | **Contract** only for non-`PG` institutions → `PENDING` | `PENDING`: **Complete institution** → `COMPLETED`. `onboardingPgCompletion` starts directly in `PENDING`. |

**Manual approval.** For all three `FOR_APPROVE*` variants, missing or blank
`processedByUserUid` in `TOBEVALIDATED` prevents [the orchestrator][fn] from running
activities or advancing. `approve` records the approver before invoking the Function;
`rejectOnboarding` instead records rejection status and reason before the invocation.

**Countersignature.** [WorkflowExecutorContractWithCountersignature][sign] reads the latest
document and signing configuration. Let `s = signingStep`, `n = requiredSignatures` and
`m = number of managing institutions`.

| Status | Condition | Action and outcome |
|---|---|---|
| `PENDING` | `s < n - m` | Wait for more signatures, status unchanged. |
| `PENDING` | `s >= n - m` | Resolve the managing institution for step `s + 1`, notify its users → `PENDING_IN_REVIEW`. |
| `PENDING_IN_REVIEW` | `s < n` | Notify the managing institution for step `s + 1`, status unchanged. |
| `PENDING_IN_REVIEW` | `s >= n` | **Complete institution** → `COMPLETED`. |

### Aggregations and imports

| `workflowType` | `REQUEST` | `PENDING` → `COMPLETED` |
|---|---|---|
| `CONTRACT_REGISTRATION_AGGREGATOR` | Generate aggregate CSV, **Request**, **Notices** → `PENDING` | **Complete aggregator**. |
| `CONFIRMATION_AGGREGATOR` | Generate aggregate CSV, **Contract** → `PENDING` | Inherits **Complete aggregator**. |
| `CONFIRMATION_AGGREGATE` | — | Create institution, onboarding and delegation; use `delegationId` to create users, store `activatedAt`, **Test products**. This is the child onboarding. |
| `INCREMENT_REGISTRATION_AGGREGATOR` | Build contract only, status unchanged. Normal entry is `PENDING`. | Resolve aggregator institution ID, process batches, create users, store `activatedAt`. |
| `IMPORT` | — | **Institution**, create users, send completion email only when `sendMailForImport` is `true`. |
| `IMPORT_AGGREGATION` | — | **Institution**, process batches, create users and invoke the completion email without the `IMPORT` flag check. |

For imports, `onboarding-ms` stores the document before triggering orchestration.
An existing onboarding can redirect the operation to `onboardingIncrement`.
User creation in an increment does not receive the institution ID resolved by the first
activity: see [R12](DESIGN_REVIEW.md#should-change-before-rollout).
[OnboardingsAggregateBatch][fn] limits concurrency, delays between batches and uses
`continueAsNew` to bound history. If a delegation exists or its lookup fails, the child
is skipped. Otherwise [CompletionServiceImpl][completion] prepares a `CONFIRMATION_AGGREGATE`
in `PENDING`. The batch counts failed children without automatically failing the aggregator.

### Users and contract updates

| `workflowType` | `REQUEST` | `PENDING` → `COMPLETED` |
|---|---|---|
| `USERS` | **Request** → `PENDING` | Create users, store `activatedAt`, send completion email. |
| `USERS_EA` | **Request** → `PENDING` | Create users, retrieve delegations, create aggregate users in parallel, wait for all, store `activatedAt`, send completion email. |
| `USERS_PG` | — | Create users and store `activatedAt`, without completion email. |
| `CONTRACT_UPDATE` | **Request** → `PENDING` | Sync product users, store `activatedAt`, activate contract, send completion email, `OVERRIDE_PENDING_ONBOARDINGS`, clear the contract update flag. |

## Common outcomes and boundaries

- In `REJECTED`, send the rejection email unless the reason is `REJECTED_BY_USER`;
  leave the status unchanged. Other statuses not handled by `execute` do not advance.
  If that email fails, the onboarding becomes `FAILED` and loses its `REJECTED` status.
- Activities with `optionsRetry` use bounded attempts and backoff. The [defaults][config]
  are 5 attempts, a first interval of 5 seconds and coefficient 5. PNPG in UAT and PROD
  uses 3 attempts with coefficient 1. Failures marked `NonRetryableRestClientException`
  stop retries.
- The main orchestrator records `FAILED` and the Durable instance ID only for
  `TaskFailedException` and `ResourceNotFoundException`. Other exceptions leave the
  onboarding in its previous status, for example when no managing institution is found
  for a countersignature.
- `onboarding-ms` saves the onboarding and then calls the Function over HTTP. If it stops
  between the two, no orchestration starts.
- `REJECT_OUTDATED_ONBOARDINGS` never runs today. One call is commented out in
  [WorkflowExecutor][executor]; the other is in `postProcessor`, which nothing invokes.
- Some activities change **other** onboardings. `OVERRIDE_PENDING_ONBOARDINGS` sets related
  requests to `OVERRIDDEN`, and `CONTRACT_UPDATE` clears a flag on the referenced
  onboarding. The override query does not include the tenant.
- [deleteOnboarding][ms] is not one of the 16 workflows. It accepts a `COMPLETED` onboarding
  of any type except `USERS` and `CONTRACT_UPDATE`, sets `DELETED` and starts a
  [separate orchestration][institution]. That orchestration cleans up institution and
  users and rejects pending contract updates. If it fails, the status remains `DELETED`.
- [onboarding-cdc][cdc] watches inserts, replacements and updates whose resulting status
  is `COMPLETED` or `DELETED`, not just status changes. Registry indexing has a separate
  filter. Downstream notifications are not implicit executor steps.

Sources: [all Java executors][workflows], [admission rules](../ONBOARDING_ADMISSION_RULES/REQUIREMENTS.md).

[fn]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/functions/OnboardingFunctions.java
[institution]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/functions/InstitutionFunctions.java
[config]: ../../../apps/onboarding-functions/src/main/resources/application.properties
[activities]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/functions/utils/ActivityName.java
[workflows]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/workflow/
[executor]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/workflow/WorkflowExecutor.java
[sign]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/workflow/WorkflowExecutorContractWithCountersignature.java
[completion]: ../../../libs/selfcare-onboarding-activities/src/main/java/it/pagopa/selfcare/onboarding/service/impl/CompletionServiceImpl.java
[ms]: ../../../apps/onboarding-ms/src/main/java/it/pagopa/selfcare/onboarding/service/impl/OnboardingServiceDefault.java
[client]: ../../../apps/onboarding-ms/src/main/java/it/pagopa/selfcare/onboarding/service/impl/OrchestrationServiceDefault.java
[mapper]: ../../../apps/onboarding-ms/src/main/java/it/pagopa/selfcare/onboarding/mapper/OnboardingMapper.java
[admission]: ../../../apps/onboarding-ms/src/main/java/it/pagopa/selfcare/onboarding/service/helper/OnboardingAdmissionHelper.java
[cdc]: ../../../apps/onboarding-cdc/src/main/java/it/pagopa/selfcare/onboarding/event/OnboardingCdcService.java
