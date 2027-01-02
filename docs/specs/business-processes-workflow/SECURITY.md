# BUSINESS_PROCESSES_WORKFLOW — Security

**Status: controls of the design.** The [implementation status](IMPLEMENTATION.md) lists the
open points. Inputs: [requirements](REQUIREMENTS.md) and [architecture](ARCHITECTURE.md).
These controls apply to both Java and declarative plans, including the period when the worker
and Durable Functions coexist.

## Required Security Inputs

| Boundary | Assets and decisions |
|---|---|
| Caller → `onboarding-ms` | Authenticated actor, tenant, product, authorization to submit, approve, reject or sign. |
| `onboarding-ms` → `workflowExecutions` → worker | Commands, competing workers, scheduled retries, child operations and incidents. |
| Worker → storage and downstream services | Tenant-owned onboardings, documents, tokens, user references, mail recipients and service credentials. |
| Product administrator → `product` | Published definitions and active bindings that determine which actions the worker performs. |
| Support → recovery tools | Execution history, decisions on uncertain effects and authorized resumption. |

The worker has no public HTTP ingress. Existing HTTP callers retain their current
authentication and network controls until they migrate. An execution record, correlation
ID or definition ID never grants access to an onboarding.

## Provisional Security Rules

### 1. Tenant and operation authorization

Source: [tenant isolation](../MULTITENANT/Step_2/SECURITY.md) and
[admission rules](../ONBOARDING_ADMISSION_RULES/REQUIREMENTS.md). Covers SELC-1.1–1.3, 1.5, 4.3.

- Derive the tenant from the trusted request context. Authorize the operation against the
  onboarding and product before recording the command. Do not accept a client-selected
  engine, plan version, next status or list of activities.
- On every claim, establish a fresh tenant scope and compare the command with the
  stored pending operation, owner, revision, workflow family and engine assignment.
  Reject unknown or inconsistent tenants without falling back to another tenant's database.
  Clear the scope after success or failure. Apply the same checks to each child.
- Include the tenant in every query that changes other onboardings, such as override and
  rejection of pending requests. The current queries do not.
- Verify the recorded positive decision and approver before advancing `FOR_APPROVE*`.
  A nonempty approver field alone cannot distinguish approval from rejection. Verify
  document ownership and expected signing step before processing a signature.
- Treat `PROCESSING_REQUESTED` as a privileged event, because it completes an onboarding
  without a human decision. Accept it only as the first command, from the operations listed
  in the [event rules](WORKFLOW_DEFINITIONS.md#events). Callers cannot choose the event.
- Authorize status queries and recovery independently. A caller who can inspect one
  onboarding must not be able to inspect or resume another by changing an identifier.

### 2. Workload identities and transport

Source: [service-token ADR](../SERVICE_TOKEN/ADR.md) and [Function App controls](../FN_VPN/SECURITY.md).
Covers SELC-2.1, 4.1–4.3.

- Give the worker its own managed identity. It needs read and write access to
  `selcOnboarding`, which contains personal data, and no direct access to `selcProduct`.
  Prefer a dedicated database role where the Cosmos DB account supports it. Otherwise
  record that anyone holding the shared connection string can alter executions.
- If Service Bus is adopted later, use [entity-scoped data roles][bus]: send for
  `onboarding-ms`, receive for the worker, administration for neither.
- Separate environment resources and restrict network access. Use TLS and tenant-scoped
  service tokens for downstream HTTP calls. Confirm that the worker can use an authorized
  token acquisition route; do not assume the existing Function subnet policy applies.
- Acquire credentials at execution time. Never persist bearer tokens, function keys or
  signed document URLs in plans, commands or execution history. Keep necessary secrets
  in Key Vault. Do not copy Function App keys into the new worker.
- Preserve existing APIM and service authorization checks when moving support endpoints.
  Revoke legacy permissions only after the last caller and recovery dependency have moved.

### 3. Definition integrity

Source: [definition format](WORKFLOW_DEFINITIONS.md) and
[OWASP Input Validation](https://cheatsheetseries.owasp.org/cheatsheets/Input_Validation_Cheat_Sheet.html).
Covers SELC-3.1–3.5, 4.3.

- Separate draft editing, production approval, binding activation and execution.
  The worker reads published versions only. Record actor, tenant, product, previous and
  new version, timestamp and decision for every activation or rollback.
- Validate definitions before publication and check compatibility when loading them.
  Allow only registered activities, typed inputs and named conditions. Reject scripts, dynamic
  class loading, arbitrary endpoints, unknown fields and unbounded fan-out or retries.
- Accept a condition or `onFailure` only on the steps for which the catalog allows it.
  Otherwise a definition could hide the failure of a mandatory step, or skip it.
- Enforce approval, signature, tenant and recipient policies in code. Definitions cannot
  disable those policies. Resolve recipients from authorized tenant data, not the plan.
- Keep published versions immutable. Include tenant and version in cache keys. If the
  pinned definition is missing or incompatible, stop before side effects; do not silently
  switch version or engine.

### 4. Data protection, replay and audit

Source: [OWASP Logging](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html).
Covers SELC-2.1–2.8, 4.3–4.4.

- **Existing exposure:** activities in [OnboardingFunctions][fn] send the serialized
  onboarding to telemetry. Do not carry these statements into the worker. Fix the Function
  separately, because it will keep running during the migration.
- Use opaque identifiers in commands. Exclude names, tax codes, addresses, contracts,
  raw request bodies and credentials from logs, failure reasons and metric labels.
  Never embed a tax code in a child ID. A hash of a tax code can be guessed, so treat
  derived and linkable identifiers as restricted data. Limit checkpoint outputs to
  required references.
- Bound command size, child count, attempts and concurrency. Alert on stalled executions,
  repeated tenant mismatches, growth in open incidents and unexpected binding changes.
- Resolve an [incident](ARCHITECTURE.md#incidents) through an authorized operation, not by
  editing execution records by hand. Resuming, confirming an effect and closing all count.
  Recheck tenant, revision, plan, command and step outcomes. Preserve the original
  idempotency key. Require explicit reconciliation for uncertain external effects.
- Audit operator identity, reason, correlation, old and new execution state and outcome.
  Restrict access to audit history. Define retention and deletion rules for checkpoints,
  failed executions and legacy Durable history before production rollout.

## Verification before rollout

| Scenario | Required evidence |
|---|---|
| An AR command references a PNPG onboarding; a reused worker thread changes tenants | No cross-tenant read or effect; scoped rejection and no leaked context. |
| Approval is missing, negative or superseded by rejection | No contract generation or transition to `PENDING`. |
| An editor attempts to publish a plan with an unknown step or missing mandatory approval | Publication fails and the current binding remains active. |
| A definition for a family that requires approval or signature declares `PROCESSING_REQUESTED`; another sets `onFailure` on user creation | Publication fails in both cases. |
| `PROCESSING_REQUESTED` arrives for an onboarding waiting for a signature | Rejected without effects. |
| A duplicate, stale child or previously committed command is claimed | No repeated domain write or remote effect. |
| A support reader requests a replay | Access denied; authorized reconciliation is attributable to its operator. |
| A downstream call fails with sensitive data in the response | Logs, traces, metrics and execution records contain only the classified error and allowed identifiers. |
| An AR onboarding completes while a PNPG onboarding has the same business keys | The PNPG onboarding is unchanged. |

## Selected Prompts

Review questions for design and release reviews:

- **Authorization:** which persisted fact proves that this actor, tenant and operation
  were authorized, independently of the execution record?
- **Configuration:** can changing a product binding skip a mandatory decision or affect
  an onboarding already in progress?
- **Recovery:** what evidence distinguishes a failed activity from one whose external
  effect succeeded but whose checkpoint was lost?
- **Retirement:** which identity, endpoint or retained record is still needed by a
  legacy onboarding that is waiting for its next event?

[bus]: https://learn.microsoft.com/azure/service-bus-messaging/authenticate-application
[fn]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/functions/OnboardingFunctions.java
