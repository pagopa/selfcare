# BUSINESS_PROCESSES_WORKFLOW — Requirements

**Status: [implemented and switched off](IMPLEMENTATION.md).** Azure Durable Functions still
runs the [current workflows](CURRENT_WORKFLOWS.md). The [architecture](ARCHITECTURE.md),
[security rules](SECURITY.md), [workflow definitions](WORKFLOW_DEFINITIONS.md) and
[worked example](ADDING_A_WORKFLOW.md) describe the target. The
[design review](DESIGN_REVIEW.md) records the findings behind the current version, and the
[engine comparison](ENGINE_COMPARISON.md) relates it to Camunda, Temporal and Durable Task.
`SELC-x.y` identifiers are local to this specification.

## Required Requirement Inputs

- **Problem:** changing the order of activities requires editing Java executors coupled to
  Durable Task. Replacing the runtime and changing the workflow rules together would make
  regressions hard to isolate.
- **First objective:** execute one transition per event without Durable Functions, keeping
  the plans in Java initially. Retire the Function App only after migrating its other responsibilities.
- **Second objective:** compose existing activities using immutable, versioned definitions
  selected by `product`. Product configuration must not execute arbitrary code.
- **Actors:** applicants, approvers, signatories, support operators, product administrators
  and internal services for the `AR` and `PNPG` tenants.
- **Out of scope:** changing [admission rules](../ONBOARDING_ADMISSION_RULES/REQUIREMENTS.md),
  public statuses, signature requirements or existing notification recipients; providing
  a visual editor or a general-purpose workflow engine for other domains.

## Functional Requirements

### 1. Entry points and transitions

- **SELC-1.1** `onboarding-ms` MUST authorize the operation, check its prerequisites and
  record a command against the onboarding. `REQUESTING` MUST wait for mandatory documents.
  Workflows that currently start in `PENDING` MUST retain that entry point.
- **SELC-1.2** The engine MUST select a transition using the definition, current status,
  event and domain conditions. An event MAY produce effects without changing status.
  Finishing one transition MUST NOT implicitly start the next.
- **SELC-1.3** Approval MUST require a recorded positive decision by an authorized approver.
  A signature MUST match the expected document and signing step. Rejection is not approval,
  even if `processedByUserUid` is present.
- **SELC-1.4** Preserve caller contracts during migration, including asynchronous start,
  bounded waiting and status lookup. An HTTP timeout MUST NOT cancel accepted work.
- **SELC-1.5** An event that starts processing without an approval or signature MUST be
  accepted only as the first command of an onboarding created in `PENDING` by an operation
  that allows it. It MUST NOT replace a pending approval or signature.

### 2. Execution and recovery

- **SELC-2.1** Accepted commands MUST remain recoverable if a process stops at any point
  after acceptance. Processing a command again MUST NOT start another logical execution.
  Concurrent commands MUST NOT overwrite each other.
- **SELC-2.2** Persist each activity outcome and only the outputs needed by later steps.
  Resume at the first unfinished step. Reconcile uncertain external effects before retrying.
- **SELC-2.3** Distinguish transient, permanent and uncertain outcomes. Bound retries,
  apply backoff and support authorized recovery. Preserve `FAILED` and the execution
  reference where required by the existing domain contract. An unexpected exception MUST
  be recorded as a failure, never left without an outcome.
- **SELC-2.4** Bound aggregate concurrency and track each child independently. A failed
  child MUST NOT automatically fail the aggregator.
- **SELC-2.5** Technical writes MUST NOT trigger business notifications. In particular,
  finishing the cleanup of a `DELETED` onboarding MUST NOT notify consumers again. Extra
  registry index refreshes are acceptable because they can be repeated without effect.
  Expose retries, failures, stalled work and how long ready work waits to be claimed, per tenant.
- **SELC-2.6** Every activity MUST declare how it behaves when repeated. A retry MUST NOT
  create a second child onboarding, delegation or institution.
- **SELC-2.7** Every activity MUST have a timeout and a retry policy. A step that repeatedly
  stops the worker MUST NOT be retried forever.
- **SELC-2.8** An execution that cannot continue MUST stop in an incident that records its
  cause and failed step. An authorized operator MUST be able to resume it without repeating
  completed steps, or to close it. Keep a history of attempts for diagnosis.

### 3. Definitions and product selection

- **SELC-3.1** `product` MUST resolve a definition by tenant, product and workflow type.
  Extend successful admission decisions for flows that use admission. For operations
  on existing onboardings, resolve the binding without introducing an admission check.
- **SELC-3.2** Pin the engine, definition ID and version when creating the onboarding,
  after any admission reconfirmation. Publication, rollback and retries MUST NOT change
  the definition of an existing onboarding.
- **SELC-3.3** Before publication, validate the schema, entry points, transitions, mandatory
  domain rules, available activities and data dependencies. A variant built from supported
  capabilities MUST NOT require a new executor or public enum value. New capabilities
  still require code and tests.
- **SELC-3.4** The [definition format](WORKFLOW_DEFINITIONS.md) MUST express all 16 current
  workflows. Events, conditions and steps MUST come from a closed catalog in code. Exactly
  one transition MUST match an event. Only steps marked optional by the catalog MAY fail
  without stopping the transition. Any difference from today's behavior MUST be documented.
- **SELC-3.5** A change to the inputs, outputs or business effect of a step MUST use a new
  step name. The old one MUST remain available while an onboarding can still need it.

### 4. Migration and operations

The [migration strategy](MIGRATION.md) defines rollout order, ownership and rollback gates.

- **SELC-4.1** Select the engine for new onboardings by tenant, product and workflow.
  Only one engine may run the transitions of a given onboarding, including during rollback.
  Deletion MUST also have one declared owner.
- **SELC-4.2** Before retiring the Function App, account for callers, scheduled tasks,
  Durable instances and nonterminal onboardings still assigned to the legacy engine.
- **SELC-4.3** Separate publication, execution and manual recovery permissions. Apply the
  [security rules](SECURITY.md) to delayed commands, children and manual recovery too.
- **SELC-4.4** An operation MAY close related onboardings, including those run by the other
  engine, only through a shared tenant-scoped update that also cancels their pending work.
  A transition already in progress MUST NOT reopen an onboarding closed this way.

## Acceptance Criteria

| Scenario | Observable result | Requirements |
|---|---|---|
| Compare all 16 workflows using simulated dependencies | Statuses, ordered activities, inputs and conditions match the catalog without duplicating real effects. | SELC-1.1–1.3, 2.4 |
| Start with and without a timeout | Every API answers as today: with the outcome within the requested wait, or before it while the work continues. | SELC-1.4 |
| `onboarding-ms` stops after saving the command but before enqueueing it; two workers then compete for it | The command is recovered and its transition committed once. | SELC-2.1 |
| Crash after creating an institution or sending email, before checkpointing | Reuse the institution ID. An unverified email opens an incident and is not resent automatically. | SELC-2.2–2.3 |
| Two signatures in the same status, then a replay of the first | Process both valid steps in order. The replay does not notify the next signatory again. | SELC-1.2–1.3, 2.1 |
| One aggregate fails and the worker restarts | The failed child is identifiable, successful children are not repeated and the parent can finish. | SELC-2.4 |
| Technical checkpoint after `COMPLETED`, or cleanup after `DELETED` | No further domain document update or CDC notification. | SELC-2.5 |
| Crash after creating a child onboarding or delegation, before checkpointing | The retry reuses the existing child or delegation. | SELC-2.6 |
| An activity raises an unclassified exception | An incident is opened and an alert is raised. | SELC-2.3, 2.8 |
| A downstream call never returns | The attempt ends at its timeout and follows the retry policy. A late result is discarded. | SELC-2.7 |
| The same step stops the worker repeatedly | After the limit, an incident is opened. Other executions continue. | SELC-2.7–2.8 |
| An operator resumes an incident after a downstream fix | Execution restarts from the failed step and the onboarding leaves `FAILED`. Completed steps do not run again. | SELC-2.8 |
| A deployment changes the output of a step used by a pinned definition | Existing onboardings keep using the old step name and its behavior. | SELC-3.5 |
| Onboarding A completes on one engine while related onboarding B is running on the other | B becomes `OVERRIDDEN` and stays so. B's late commit is rejected. | SELC-4.4 |
| Load the 16 published definitions | All pass validation. Their ordered steps match the Java plans, except for the [documented differences](WORKFLOW_DEFINITIONS.md#differences-from-the-current-code). | SELC-3.3–3.4 |
| Send `PROCESSING_REQUESTED` to an onboarding waiting for a signature | Rejected without effects. | SELC-1.5 |
| An import without `sendMailForImport`, retried after a crash | The email is recorded as `SKIPPED` and the saved result is reused. | SELC-2.2, 3.4 |
| GPU attachment generation fails permanently | The failure raises an alert, the approval request is sent and the status becomes `TOBEVALIDATED`. | SELC-3.4 |
| Publish a variant, then roll it back | Only new onboardings change versions. Invalid definitions are rejected before activation. | SELC-3.1–3.3, 4.1 |
| Tenant mismatch or unauthorized recovery | No domain effect; sanitized audit record of the rejection. | SELC-4.3 |
| Legacy onboarding awaiting signature with no running Durable instance | Retirement is blocked until the onboarding finishes or is explicitly migrated. | SELC-4.2 |

## Open Questions

The [design review](DESIGN_REVIEW.md#decisions-to-confirm) lists recommendations for engine, transport,
pilot, deletion and email failures. These questions also remain open:

- What latency, timeout, retry, concurrency and retention limits should apply per environment?
  Measure existing workloads before setting rollout thresholds.
- Do measured latency and load require Service Bus? See the
  [conditions](DESIGN_REVIEW.md#when-to-add-service-bus).
- Which downstream services support idempotency keys or outcome lookups? Define who
  reconciles unverifiable effects, especially SMTP delivery.
- How long should legacy onboardings drain before an assisted migration is required?
