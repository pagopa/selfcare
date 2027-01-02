# BUSINESS_PROCESSES_WORKFLOW — Architecture

**Implemented and switched off:** see the [implementation status](IMPLEMENTATION.md). The
[requirements](REQUIREMENTS.md) define the target behavior. See
[current workflows](CURRENT_WORKFLOWS.md) for the implementation being replaced,
[security](SECURITY.md) for trust boundaries, [workflow definitions](WORKFLOW_DEFINITIONS.md)
for the declarative format and [adding a workflow](ADDING_A_WORKFLOW.md) for a complete
example. The [design review](DESIGN_REVIEW.md) explains why this version starts without a
message broker and which decisions are still open. The
[engine comparison](ENGINE_COMPARISON.md) explains what we take from Camunda and Temporal.

## Required Architecture Inputs

- **Unit of work:** one transition for one onboarding in one tenant. No process needs to
  stay alive between application, approval and signature. Two different events can leave
  the onboarding in the same public status.
- **Existing responsibilities:** [onboarding-ms](../../apps/onboarding-ms.md) accepts operations;
  [product](../../apps/product.md) decides admission; [onboarding-functions](../../apps/onboarding-functions.md)
  runs activities and orchestrations; [onboarding-cdc](../../apps/onboarding-cdc.md) propagates changes.
- **Constraints:** Java and Quarkus, Azure Container Apps, Cosmos DB for MongoDB and
  tenant-specific data and identities. Do not assume distributed transactions across
  the database, `document-ms` and external services. Cosmos DB supports
  [transactions][tx] within one unsharded collection, not across collections.
- **Change notifications:** `onboarding-cdc` reacts to any write on a completed or deleted
  onboarding. [Cosmos DB change streams][streams] do not report which fields changed.
- **Durable capabilities to replace:** execution history, retries and timers, intermediate
  results, child coordination, diagnostics and recovery.

## Initial Architecture (Provisional)

### Components and flow

```mermaid
flowchart LR
    Caller[Callers] --> MS[onboarding-ms]
    MS -->|Admission or binding| P[product]
    P --> D[(selcProduct: workflowDefinitions)]
    MS -->|1. Domain operation and pending command| O[(selcOnboarding: onboardings)]
    MS -->|2. Enqueue| E[(selcOnboarding: workflowExecutions)]
    W[onboarding-worker] -->|3. Claim, checkpoints and retries| E
    W -->|Read pinned version| P
    W -->|Activities| S[Domain services]
    W -->|4. Conditional commit and recovery scan| O
    O --> C[onboarding-cdc]
```

**Phase 1: replace the runtime.** Extract Java plans from the executors without
`TaskOrchestrationContext`. A Quarkus worker on Container Apps claims executions from
MongoDB and has no public HTTP ingress. Reuse activity service logic instead of invoking a
Function per step. Keep at least one replica running: polling and the recovery scan must
continue when there is no traffic. Start with a fixed number of replicas.

**Phase 2: replace hard-coded activity selection.** A second plan provider retrieves a
published definition through the `product` API. Both providers return the same plan model
to the same runner, with the same events, conditions and optional steps. The definition collection and version lookup in the diagram are needed
only in this phase.

| Component | Responsibility |
|---|---|
| `WorkflowPlanProvider` | Return a Java plan or a published definition for the pinned version. |
| `TransitionResolver` | Validate status, event and prerequisites; evaluate the [decision](WORKFLOW_DEFINITIONS.md#conditions-on-a-transition) if there is one; select exactly one transition. |
| `ActivityRegistry` | Map known codes to typed Java handlers, inputs, outputs, accepted conditions, whether the step can be optional, and its [timeout and retry policy](#activity-retries). |
| `ExecutionStore` | Enqueue and claim work; track leases, steps, outcomes, retries and recovery. |
| `WorkflowRunner` | Execute the plan, coordinate children and commit the outcome. |

### Command and storage model

An internal command references a recorded operation. It is neither proof of authorization
nor a copy of the onboarding document.

```json
{
  "schemaVersion": 1,
  "tenantId": "AR",
  "onboardingId": "example-42",
  "commandId": "example-42-signature-2",
  "event": "SIGNATURE_RECORDED",
  "expectedRevision": 7,
  "correlationId": "example-process-42"
}
```

| Store | Fields and invariants |
|---|---|
| `selcOnboarding.onboardings` | Domain status, `engine`, `definitionId`, `definitionVersion`, `revision`, `pendingCommand`, `lastAppliedCommandId`. At most one unfinished command per onboarding. Change these fields with field-level updates only. |
| `selcOnboarding.workflowExecutions` | `_id` built from tenant, onboarding and command, so a duplicate insert fails. Plan version, execution status, lease owner, expiry and generation, attempts, `nextAttemptAt`, step outcomes, output references, history of attempts and open [incident](#incidents). This collection is both queue and technical history. Index the fields used to find due work. |
| `product` | Immutable definition per tenant, ID and version. A separate active binding selects the version for new onboardings only. |

1. **Accept.** `onboarding-ms` validates tenant, authority, status and prerequisites.
   Persist `pendingCommand` with the domain operation in one conditional document write,
   checking the revision and absence of other pending work. Return the original correlation
   for a duplicate; reject an incompatible concurrent command rather than overwriting it.
   Signature identity includes the document and signing step. Accept `PROCESSING_REQUESTED`
   only as the first command of an onboarding created in `PENDING`, in the same write that
   creates it.
2. **Prepare external inputs.** If an upload is required, record `PREPARING` before
   calling `document-ms`. On confirmation, persist the reference and mark the command
   `READY`. After a crash, look up the document by correlation before proceeding.
   If the outcome cannot be verified, open an [incident](#incidents).
3. **Enqueue.** `onboarding-ms` inserts a `READY` execution. A duplicate-key error means it
   is already enqueued. If the process stops before this insert, the worker's recovery scan
   finds the pending command without an execution and inserts it. The scan resumes from a
   saved position in time, with an overlap to cover late writes and clock differences.
4. **Claim.** The worker atomically selects an execution that is ready, due for retry or
   holds an expired lease. The same update sets the lease owner and expiry and increments
   the generation. Then reload the onboarding. If `lastAppliedCommandId` is this command,
   the commit already happened: mark the execution `SUCCEEDED`. Otherwise match tenant,
   engine, command and revision; on a mismatch, close it as `SUPERSEDED` without effects.
   Never reinterpret an old command against a newer domain status. Cosmos DB is read with
   session consistency, so a worker can see the onboarding as it was before the command:
   believe a mismatch only if a second read, ten seconds later, confirms it.
5. **Execute.** Before the first step, persist the selected transition, the decision inputs
   and the result of every step condition. Retries reuse them. Run the steps in order,
   recording outputs before advancing. Record a step whose condition is false as `SKIPPED`.
   Renew the lease during long steps and reject checkpoint writes from an older generation.
   For example, `CREATE_INSTITUTION` produces the `institutionId` consumed by
   `CREATE_ONBOARDING`. Contracts stay out of the execution record. Domain values written by
   steps, such as `institution.id` or `activatedAt`, belong to the same transition and do not
   change the revision.

   For each attempt, also append the step, start, end, outcome, classified error and worker
   revision to the history. The runner never reads this history to decide what to do.
6. **Commit.** After the last step, persist `COMMITTING`. The next action depends on the
   status with which the command was recorded:
   - **Work still in progress** (for example `REQUEST` or `PENDING`). In one domain update
     conditioned on tenant, onboarding, revision, engine and pending command, apply the
     outcome, increment the revision even for a self-transition, set `lastAppliedCommandId`
     and clear the pending command. Then mark the execution `SUCCEEDED`. After a crash
     between the two writes, the marker permits finalization without repeating any step.
     Before accepting another command, `onboarding-ms` closes the previous execution if it
     is still open, so that the marker is never overwritten too early.
   - **Already final** (`DELETED` or `REJECTED`). Mark only the execution `SUCCEEDED` and
     do not write the onboarding again. The pending command stays as a record; its existing
     execution prevents another run, and these statuses accept no further commands. Do not
     purge that execution while the recovery scan could still revisit the onboarding.

For bounded HTTP waits, `onboarding-ms` reads the status of the execution. When the deadline
expires it answers as today, `200` or `204`, and the work continues. An incident during the wait
is an error.
Inventory fields used by clients of Durable status URLs and provide an authorized equivalent
before removing those URLs. The polling interval adds to every bounded wait, so choose it
from the agreed waiting times.

### Effects on other onboardings

Some operations change onboardings other than their own: completion can override pending
requests, deletion can reject pending contract updates, and completing a contract update
clears a flag on the referenced onboarding. During migration the target may belong to the
other engine. Use one shared operation, available to both engines, with these rules:

- Select targets by tenant, business keys and expected status, never by status alone.
- In the same atomic update, set the new status, increment `revision` and remove
  `pendingCommand`. A worker already processing the target then fails its commit condition
  and closes that execution as `SUPERSEDED`. Effects already produced are not undone.
- Make Function status writes conditional on tenant and expected status, so that a legacy
  transition cannot reopen an onboarding closed in the meantime.
- Clear the contract update flag only if it is still set. A retry then writes nothing and
  does not emit a second change event.

### Failure handling and child workflows

| Case | Recovery |
|---|---|
| Transient failure | Persist `RETRY_WAIT`, attempt and `nextAttemptAt`. Any worker can claim it when due. No sleeping worker. |
| Uncertain remote effect | Use a stable key per command, step and logical recipient, not per attempt. Query the recipient or rely on its idempotency contract. For unverifiable SMTP delivery, open an [incident](#incidents) instead of resending automatically. |
| Permanent failure or exhausted attempts | Open an [incident](#incidents). Apply `FAILED` where required and retain the execution reference. A business rejection is not a technical failure. |
| A step exceeds its timeout | Treat the attempt as failed. The remote effect may still have happened, so apply the activity's retry rule. Discard a result that arrives later. |
| Failure of an [optional step](WORKFLOW_DEFINITIONS.md#optional-steps) | Record the failed step, raise an alert and run the next one. Applies only after retries are exhausted or the failure is permanent. |
| Unexpected exception, or a decision outcome without a transition | Open an incident. Never leave an accepted command without an outcome. |
| Inconsistent command | Close the execution with a sanitized reason. Do not change the onboarding. Resuming requires an authorized decision. |
| Crash or lost lease | Another worker claims the execution after the lease expires, resumes at the first unfinished step or completes the commit. After the allowed number of lease expiries on the same step, open an incident. |

For aggregations, persist a batch cursor, child references and per-child outcomes.
Give each child its own stable command and execution. Release the parent's lease in
`WAITING_CHILDREN` and set `nextAttemptAt`; each wake-up checks the children and resumes
once the batch has all outcomes. Bound concurrency and delay between batches. Distinguish
skipped, failed and successful children. Do not apply this best-effort policy to `USERS_EA`
or test products, which currently wait for all tasks to succeed.

### Incidents

An execution that cannot continue on its own stops in `NEEDS_REVIEW` and raises an alert. The
incident records the failed step, attempts, time and one of these causes:

| Cause | Onboarding status |
|---|---|
| `PERMANENT_FAILURE`, `RETRIES_EXHAUSTED`, `REPEATED_CRASH`, `DEADLINE_EXCEEDED`, `UNEXPECTED_ERROR` | `FAILED`, as today. Unchanged if already `REJECTED` or `DELETED`. |
| `UNCERTAIN_EFFECT` | Unchanged |

Save the incident first, then set `FAILED` on the condition that the command is still pending.
If the worker stops between the two writes, the recovery scan completes the second one. Setting
`FAILED` does not change `revision` or `pendingCommand`. A signature is refused, as today. A
rejection is still accepted: it closes the incident and replaces the pending command.

The incident also keeps the time of the command. Resuming renews the one on the onboarding, so the
two differ from then on, and every write about the old incident is refused: a late `FAILED` of the
worker, or the decision of a second operator.

After fixing the cause, an [authorized operator](SECURITY.md#4-data-protection-replay-and-audit)
chooses one action, with `/v1/workflow-executions` of `onboarding-ms`:

- **Resume.** If the onboarding is `FAILED`, first restore the status saved with the command,
  in one conditional update that also renews the time of the command. Then reset the attempts and
  mark the execution `READY`. Completed steps do not run again. For an uncertain effect, it means
  that the effect did not happen: it is repeated. If `onboarding-ms` stops between the two writes,
  only resuming again is accepted.
- **Confirm the effect.** For an uncertain effect that did happen, record the step as completed
  with its output and continue.
- **Close.** Apply `FAILED` unless the status is already final, clear the pending command and
  end the execution. If the status is final, do not write the onboarding.

An import whose contract was never stored can only be closed, and sent again by the caller.

Never purge an execution with an open incident.

### Activity retries

A crash can happen after an effect but before its checkpoint, so each handler must declare
how it behaves when repeated.

| Activity | Today | Rule for the worker |
|---|---|---|
| Create institution | Searches first, then creates. PNPG always calls creation. | Reuse the ID already stored on the onboarding. Confirm the PNPG case with `institution-ms`. |
| Create users | `user-ms` accepts an existing role. | Repeat safely. |
| Save contract token | `document-ms` returns the existing unsigned document. | Repeat safely. Do not rebuild a contract whose token is already saved. |
| Create child onboarding | New random ID on every call. | Derive the ID from the parent and the aggregate's tax code and subunit. Insert only if absent; never replace a child that may have progressed. |
| Create delegation | Conflict if an active delegation exists. | On conflict, look it up, check that it matches and reuse its ID. |
| Update expiry | Rewrites the whole document from an earlier copy. | Update only the expiry fields. |
| Send email | No delivery key. | Checkpoint each recipient. If delivery is uncertain, open an incident. |
| Ask `user-ms` to send an email | A failure is only logged. | Checkpoint each recipient. If it is refused, raise an alert and continue without repeating it. |

The catalog also declares a timeout and a retry policy for each activity:

| Setting | Rule |
|---|---|
| Timeout | Longest duration of one attempt. HTTP client timeouts must be shorter, so that calls end before the step does. |
| Attempts, first interval, coefficient and maximum interval | Start from the [current values](CURRENT_WORKFLOWS.md#common-outcomes-and-boundaries), then adjust them with measurements. |
| Non-retryable errors | Errors that stop at the first attempt, such as invalid data. |

Lease expiries have their own counter and limit. A worker that shuts down normally releases
its leases, so deployments do not count as crashes. A transition also has a maximum duration.
Once it is exceeded, open an incident instead of scheduling another attempt. Waiting for
children has a separate limit.

These settings live with the code, not in the definitions, so that a new definition cannot
weaken them.

### Definition lifecycle

Keep the existing `workflowType` as the domain family. Add a versioned reference to the
[admission response][decision] and persist it after the final admission check. Operations
that bypass admission today, including the `USERS_PG` pilot, need a separate binding lookup
for their existing product and type. A child must have its own pinned binding, not inherit
its parent's activity list.

The `workflowDefinitions` collection belongs to `product`, which stores each JSON
definition as a [native MongoDB document](WORKFLOW_DEFINITIONS.md#storage-in-mongodb). Publish immutable
versions only after [validating them](WORKFLOW_DEFINITIONS.md#validation-before-publication) against a
catalog supported by all active worker revisions. Cache by tenant, definition ID and version.
`workflowBindings` holds the active version of each product and workflow type, with its history.
Without a binding, new onboardings use the plan in the code.
If a pinned version is unavailable, retry, then open an incident; never substitute the latest
version. Retain old definitions and compatible handlers while any onboarding or permitted replay needs them.

The runner chooses by `(from, on)` and, where needed, a named outcome. For countersignatures,
the outcomes come from one typed signing decision and exclude each other. They are not
expressions evaluated against document fields. Persist the outcome and document version.
Each signature needs a new event even when `from` equals `to`. Rejection handling and
mandatory domain checks remain outside editable plans.

### Rollout and Function App retirement

The [migration strategy](MIGRATION.md) separates the runtime change from the move to
declarative plans. It defines how to route new and existing onboardings, compare outcomes,
pause a rollout and retire the legacy runtime. Moving the 16 workflows alone does not
remove the following [Function App responsibilities][functions]:

| Current responsibility | Proposed destination or retirement condition |
|---|---|
| `StartOnboardingOrchestration`, aggregate batches, attachment generation and tokens | `onboarding-ms` command acceptance and worker activities. Migrate direct attachment callers too. |
| `TriggerDeleteInstitutionAndUser`, contract update campaigns | Authorized command handlers and separate background work, not steps injected into every onboarding. Deletion keeps a [single declared owner](MIGRATION.md#1-establish-ownership-before-routing-traffic) until its handler moves. |
| `Notification`, resend and count operations | Migrate `onboarding-cdc` to a notification handler and move support operations behind existing API policies. Preserve tenant-specific delivery rules. |
| External acknowledgments, checks, test and webhook endpoints | Identify owners and callers, move required contracts or explicitly retire unused endpoints. |
| Durable purge timers and task history | Retain until the last legacy instance and retention obligations are resolved. Use a separate execution-history retention policy afterward. |

Check `onboarding-ms`, `onboarding-bff`, `onboarding-cdc`, APIM policies, support tools and
scheduled jobs for remaining calls. **Zero active Durable instances is not sufficient:**
an onboarding awaiting approval or signature can still require the old engine. Drain or
explicitly migrate every legacy assignment, reconcile outstanding effects, then remove
obsolete routes, credentials, deployment jobs and Function App infrastructure per environment.

### Alternatives

- **Service Bus as transport.** It delivers work faster and supports scaling on queue
  length, but PNPG has no namespace today and it adds failure modes to test. Add it only
  if the [measured conditions](DESIGN_REVIEW.md#when-to-add-service-bus) are met. Messages
  would then signal ready work; `workflowExecutions` would remain the source of truth.
- **Ordinary Functions as consumers.** They would remove Durable Task but retain a second
  runtime and its deployment model. A dedicated worker can scale independently of the API.
- **Durable Task SDK on Container Apps.** It removes the Functions host but keeps the Durable
  Task model, with state in a new managed service. It is the closest ready-made alternative:
  [test it on the pilot](ENGINE_COMPARISON.md#test-before-building-the-worker) before building
  the worker.
- **Temporal or Camunda.** We reuse several of their ideas, but each adds a platform to
  operate. The [comparison](ENGINE_COMPARISON.md) lists the conditions for reconsidering them.

## Requirement Traceability

| Requirements | Design decision |
|---|---|
| SELC-1.1–1.5 | Authorized command acceptance, explicit transition resolution, bounded status lookup |
| SELC-2.1–2.3 | Pending command stored with the domain change, recovery scan, leases, conditional writes, checkpoints and reconciliation |
| SELC-2.4–2.6 | Independent child outcomes, separate execution collection, operational metrics and retry rule per activity |
| SELC-2.7–2.8 | Timeout and retry policy per activity, crash limit, [incidents](#incidents) and history of attempts |
| SELC-3.1–3.5 | Product bindings, pinned versions, validated activity registry, [closed definition format](WORKFLOW_DEFINITIONS.md), step names as contracts |
| SELC-4.1–4.4 | Single-engine ownership, shared operation for effects on other onboardings, retirement gates and [security controls](SECURITY.md) |

## Dependency Rules

- `product` owns selection and publication, not execution history. The worker never reads
  `selcProduct` directly. `product` never calls the worker to execute onboarding steps.
- `onboarding-ms` owns incoming domain decisions. The worker can apply only the recorded
  transition and must not infer approval from an execution record or a status alone.
- Plan selection does not call downstream services with side effects. Handlers own those
  calls and expose explicit results. Domain services do not depend on worker or Durable APIs.
- `onboarding-cdc` remains a consumer of domain changes, not a scheduler for workflow steps.

[decision]: ../../../apps/product/src/main/java/it/pagopa/selfcare/product/model/dto/response/OnboardingDecisionResponse.java
[functions]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/functions/
[tx]: https://learn.microsoft.com/azure/cosmos-db/mongodb/use-multi-document-transactions
[streams]: https://learn.microsoft.com/azure/cosmos-db/mongodb/change-streams#current-limitations
