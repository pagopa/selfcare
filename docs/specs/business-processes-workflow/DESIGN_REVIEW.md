# BUSINESS_PROCESSES_WORKFLOW — Design review

**Status: review of the first draft, with a revised proposal.** The other documents in this
folder already include the corrections below. The [implementation status](IMPLEMENTATION.md)
says what was done for each finding. The [open decisions](#decisions-to-confirm) still need
confirmation: the code follows the recommendations, but the Durable Task SDK was not tested.

## Verdict

The direction holds: one command per transition, a Quarkus worker, versioned plans pinned
to each onboarding, and the runtime moved before the plans. Three parts of the first draft
do not hold:

- **It would have produced wrong results in five cases** (R1–R5). They come from existing
  code that the draft had not accounted for.
- **Its transport was heavier than the problem requires.** It combined an outbox, Service
  Bus sessions, leases and a recovery scan. The last two already provide claiming, retries
  and recovery. The revised proposal starts without a broker.
- **Its JSON format covered only half of the workflows** (R11). The revised format covers all 16.

## Findings

### Must be resolved before the worker handles real onboardings

| ID | Finding and evidence | Consequence | Correction |
|---|---|---|---|
| **R1** | **Completing one onboarding changes others.** [`overridePendingOnboardings`][completion] sets other onboardings to `OVERRIDDEN`; [`rejectPendingContractUpdates`][service] sets related contract updates to `REJECTED`. Neither query includes the tenant, and status writes in the Function filter only on `_id`. | While both engines run, either one can close an onboarding owned by the other. A late commit can then bring it back to `PENDING` or `COMPLETED`. | Define superseding as a shared, tenant-scoped operation that also invalidates pending work. Make every status write conditional. See [cross-onboarding effects](ARCHITECTURE.md#effects-on-other-onboardings). |
| **R2** | **Clearing a command can send a second notification.** [`onboarding-cdc`][cdc] reacts to any write on a document in `COMPLETED` or `DELETED`. It cannot filter by changed field: [Cosmos DB change streams][streams] do not return `updateDescription`. | Deletion sets `DELETED`, then runs its cleanup. Removing `pendingCommand` afterwards would notify consumers twice. | For commands recorded with a final status, store the outcome only in `workflowExecutions`. See [commit](ARCHITECTURE.md#command-and-storage-model). |
| **R3** | **Deletion bypasses the engine choice.** [`deleteOnboarding`][ms] always calls `TriggerDeleteInstitutionAndUser`, a separate orchestration. It accepts every type except `USERS` and `CONTRACT_UPDATE`. | An onboarding completed by the worker would still be cleaned up by the Function, with no declared owner. | Assign deletion as its own operation, with one owner per environment. See [migration](MIGRATION.md#1-establish-ownership-before-routing-traffic). |
| **R4** | **One activity rewrites the whole document.** [`updateOnboardingExpiringDate`][service] calls the entity `update` with the copy loaded when the transition started. It runs on approval for `FOR_APPROVE` and `FOR_APPROVE_GPU`. | It can undo concurrent changes and drop `engine`, `revision` or `pendingCommand`, which its model does not declare. | Update only `expiringDate` and `updatedAt`. |
| **R5** | **Some activities are not safe to retry.** The child onboarding gets a [random ID][mapper] on each attempt. [`createDelegation`][delegation] returns a conflict if the first attempt succeeded. Emails have no delivery key. | A crash between the effect and its checkpoint creates a second child, fails a valid aggregation or repeats an email. | Apply the [rule for each activity](ARCHITECTURE.md#activity-retries). |

### Should change before rollout

| ID | Finding and evidence | Correction |
|---|---|---|
| **R6** | **Service Bus is not available for both tenants.** Terraform creates a [namespace for internal events][bus] in `dev-ar`, `uat-ar` and `prod-ar` only. The first draft mentioned neither that namespace nor its absence in PNPG. | Start without a broker. Consider reusing that namespace only if the [conditions below](#when-to-add-service-bus) are met. |
| **R7** | **Unexpected errors leave no outcome.** The [main orchestrator][fn] records `FAILED` only for `TaskFailedException` and `ResourceNotFoundException`. For example, a countersignature with no managing institution raises `GenericOnboardingException` and leaves the status unchanged. | Open an [incident](ARCHITECTURE.md#incidents) for every unclassified exception and raise an alert. |
| **R8** | **`USERS` is not the simplest pilot.** It needs a contract, a token, two emails and a signature. `USERS_PG` has two activities, starts in `PENDING` and sends no completion email. | Start with `USERS_PG`. It requires bounded waiting first: [`onboarding-ms`][pg] asks the Function to wait 70 seconds, although its [HTTP client][msconf] stops reading after 60. Agree on the real limit. |
| **R9** | **Telemetry contains full onboarding payloads.** [Function activities][fn] log the serialized onboarding, which can include personal data. | Do not copy these log statements into the worker. Treat the existing exposure as a separate fix. See [security](SECURITY.md#4-data-protection-replay-and-audit). |
| **R10** | **Creating the collection can fail in PNPG.** The deployment identity has the lock role on the [AR Cosmos DB resource group][lock] only. | Grant the role for PNPG, or create `workflowExecutions` without the Terraform lock there. |
| **R11** | **The JSON format could express 8 of 16 workflows.** It had no event for onboardings that start in `PENDING`, including the `USERS_PG` pilot. It also had no conditions and no way to continue after a failed step. | Add one event, named conditions and optional steps, all from a closed catalog. The [definitions](WORKFLOW_DEFINITIONS.md) of the 16 workflows show the coverage. |
| **R12** | **An increment can create users without an institution ID.** The [increment executor][increment] passes to `CreateUsers` the copy serialized before the ID was resolved. For a product without a parent, `onboarding-ms` [does not fill the ID][persistence] and [`user-ms` requires it][userdto]. The request is expected to fail after the aggregates have been processed. Found by reading the code, not reproduced. | Pass the resolved ID to user creation. Add an integration test whose request has no `institution.id`: the current fixture already contains it. |

### Verified, no change needed

- **User creation** can be repeated: `user-ms` returns `200` if the user already has a role
  on the product.
- **Saving the contract token** can be repeated while the document is unsigned:
  `document-ms` returns the existing record.
- **Registry indexing** can be repeated: `registry-proxy` uses merge-or-upload, or delete
  for `OVERRIDDEN`. An extra refresh costs a call but has no business effect.
- **`persistOrUpdate` in `onboarding-ms`** is used only for a new `USERS_PG` onboarding with
  a new ID, so it does not have the problem described in R4.

## Revised proposal

The worker claims executions directly from MongoDB. A new `workflowExecutions` collection
acts as both queue and technical history.

| Aspect | First draft: Service Bus | Revised: claim from MongoDB |
|---|---|---|
| Components to operate | Database, broker, dispatcher, recovery scan | Database and recovery scan |
| Order for one onboarding | Sessions, plus database checks | One pending command per onboarding |
| Exclusive processing | Message lock, plus lease | Lease |
| Delayed retry | Republish when due | `nextAttemptAt` becomes due |
| Failed messages | Dead-letter queue, plus execution state | Execution state |
| Tenants | AR only today | AR and PNPG |
| Reaction time | Near-immediate delivery | Up to one polling interval |
| Scaling | By queue length | Fixed replicas at first |
| Main cost | More failure modes to test | Continuous queries on Cosmos DB, at least one replica always running |

The rest of the design does not depend on this choice. `onboarding-ms` still records the
command with the domain change, and plans, activities and commit rules stay the same.
Adding a broker later changes only how the worker learns that work is ready.

The [comparison with Camunda and Temporal](ENGINE_COMPARISON.md) later added timeouts, a retry
policy for each step, a limit on crashes, incidents that can be resumed, a history of attempts
and stable step names.

### When to add Service Bus

Add it if measurements from the pilot or a load test show one of these:

- polling cannot meet the agreed waiting time at an acceptable Cosmos DB cost;
- aggregation peaks need scaling based on the amount of waiting work;
- another service must receive the same commands.

Even then, `workflowExecutions` remains the source of truth and messages only signal that
work is ready. Load, latency and query cost have **not** been measured yet.

## Why revisit the 2023 choice

A [2023 RFC][rfc] chose Durable Functions over five alternatives. One of them, the outbox,
is close to this proposal: save the work in a collection and let a separate service run it.

| Reason given in 2023 | Today | With the worker |
|---|---|---|
| Saving to the database is the only step that can fail before answering the user | The RFC planned to start workflows from the change feed. Instead, `onboarding-ms` saves and then [calls the Function over HTTP][start]. If that call fails, the onboarding stays saved and we found no automatic restart. | The command is saved with the onboarding, and the recovery scan starts it. |
| Workflows are easy to build, with retries included | Retries are included. The order of activities is spread over 16 executors. | Order moves to plans, then to definitions. **We must build retries and recovery ourselves**, unless the [SDK test](ENGINE_COMPARISON.md#test-before-building-the-worker) succeeds. |
| Onboarding is separate from the other domains | Achieved. | Unchanged. |

## Changes needed in the current code

These changes are useful even if the migration stops. Each can be released on its own.

| Change | Finding | Needed before |
|---|---|---|
| Make Function status writes conditional on tenant and expected status | R1 | Pilot |
| Add tenant and invalidation of pending work to override and reject queries | R1 | Pilot |
| Declare who owns deletion | R3 | Pilot |
| Update only the expiry fields | R4 | Wave 4, human approval |
| Derive a stable child ID and look up an existing delegation | R5 | Wave 6, aggregations |
| Pass the resolved institution ID to user creation in the increment | R12 | Wave 6, aggregations. Worth releasing earlier, because it affects today's behavior. |

## Decisions to confirm

| Decision | Recommendation | Alternative and trade-off |
|---|---|---|
| Engine | Own worker as the baseline, after a time-boxed test of the Durable Task SDK on `USERS_PG` | Adopt the SDK if it [passes the test](ENGINE_COMPARISON.md#test-before-building-the-worker): less recovery code to write, but a new managed service and orchestrators that must stay deterministic. |
| Transport | Claim from MongoDB | Service Bus from the start: faster reaction, but a new namespace for PNPG and more failure modes. |
| Pilot | `USERS_PG` | `USERS`: covers signatures and email earlier, with greater impact if it fails. |
| Deletion during migration | Keep it on the Function until its handler moves | Move it before the pilot: one engine sooner, but a later start. |
| Failed rejection email | Keep `REJECTED` and open an incident on the execution only | Keep today's behavior, which replaces `REJECTED` with `FAILED`. |
| Failed GPU attachments | Continue and raise an alert (`onFailure: CONTINUE`), which keeps today's outcome | Stop before the approval request: the approver always finds the attachments, but a document error blocks the onboarding. |
| Uncertain email delivery | Stop for review | Resend automatically: less manual work, but recipients can receive duplicates. |

## Not verified

- **Idempotency when creating a PNPG institution.** With `forceInstitutionPersist` the
  Function always calls the creation endpoint. Check how `institution-ms` handles a repeat
  before wave 3.
- **Actual retry duration of Durable Functions.** The configured values are in the
  [current workflows](CURRENT_WORKFLOWS.md#common-outcomes-and-boundaries). Measure real
  durations before setting worker limits.
- **Effect of R12 in production.** Check for `INCREMENT_REGISTRATION_AGGREGATOR` onboardings in
  `FAILED` with new users and a product without a parent.
- **Cost and behavior of the Durable Task SDK.** The assessment uses the documentation only.
- **Current volumes and latency per workflow.** They are an exit condition of the baseline
  stage in the [migration strategy](MIGRATION.md#2-prepare-and-prove-compatibility).

[completion]: ../../../libs/selfcare-onboarding-activities/src/main/java/it/pagopa/selfcare/onboarding/service/impl/CompletionServiceImpl.java
[service]: ../../../libs/selfcare-onboarding-activities/src/main/java/it/pagopa/selfcare/onboarding/service/impl/OnboardingServiceImpl.java
[mapper]: ../../../libs/selfcare-onboarding-activities/src/main/java/it/pagopa/selfcare/onboarding/mapper/OnboardingMapper.java
[fn]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/functions/OnboardingFunctions.java
[increment]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/workflow/WorkflowExecutorIncrementRegistrationAggregator.java
[persistence]: ../../../apps/onboarding-ms/src/main/java/it/pagopa/selfcare/onboarding/service/helper/OnboardingPersistenceHelper.java
[userdto]: ../../../apps/user-ms/src/main/java/it/pagopa/selfcare/user/controller/request/AddUserRoleDto.java
[ms]: ../../../apps/onboarding-ms/src/main/java/it/pagopa/selfcare/onboarding/service/impl/OnboardingServiceDefault.java
[pg]: ../../../apps/onboarding-ms/src/main/java/it/pagopa/selfcare/onboarding/service/helper/OnboardingPgHelper.java
[start]: ../../../apps/onboarding-ms/src/main/java/it/pagopa/selfcare/onboarding/service/impl/OrchestrationServiceDefault.java
[rfc]: https://pagopa.atlassian.net/wiki/spaces/SCP/pages/710901785
[msconf]: ../../../apps/onboarding-ms/src/main/resources/application.properties
[cdc]: ../../../apps/onboarding-cdc/src/main/java/it/pagopa/selfcare/onboarding/event/OnboardingCdcService.java
[delegation]: ../../../apps/institution-ms/core/src/main/java/it/pagopa/selfcare/mscore/core/DelegationServiceImpl.java
[bus]: ../../../infra/core/_modules/internal_events/internal_events.tf
[lock]: ../../../infra/bootstrap/prod-ar/locals.tf
[streams]: https://learn.microsoft.com/azure/cosmos-db/mongodb/change-streams#current-limitations
