# BUSINESS_PROCESSES_WORKFLOW — Adding a workflow

**Worked example for phase 2 of the [architecture](ARCHITECTURE.md).**
The JSON below uses the [definition format](WORKFLOW_DEFINITIONS.md), which also contains the
definitions of the 16 current workflows. Publish definitions with the API of `product`, never by
writing to its database. They apply only to onboardings assigned to the worker, and today
[there are none](IMPLEMENTATION.md).

## 1. Identify the change

Suppose a product already uses [`FOR_APPROVE`](CURRENT_WORKFLOWS.md) and wants the
institution to receive an acknowledgment when it submits its request. The approver must
still receive the approval request, and the contract must still wait for approval.

Create a definition named `approval-with-receipt`. Keep `workflowType: FOR_APPROVE`:
the admission decision, authorization rules and public status vocabulary have not changed.
The only new behavior is the first step of `REQUEST_SUBMITTED`.

The worker already has a receipt handler based on
[the registration email used by `FOR_APPROVE_PT`][pt]. Confirm that the tenant's template,
institution digital address, requester information and product expiry are suitable for
this product; see [OnboardingServiceImpl.sendMailRegistration][mail]. If not, add and
test an appropriate handler or template before activation.

## 2. Draft an immutable definition

```json
{
  "schemaVersion": 1,
  "tenantId": "AR",
  "definitionId": "approval-with-receipt",
  "definitionVersion": 1,
  "workflowType": "FOR_APPROVE",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "SEND_REGISTRATION_RECEIPT" },
        { "step": "SEND_APPROVAL_REQUEST" }
      ],
      "to": "TOBEVALIDATED"
    },
    {
      "from": "TOBEVALIDATED",
      "on": "APPROVAL_RECORDED",
      "steps": [
        { "step": "BUILD_CONTRACT" },
        { "step": "SAVE_TOKEN_WITH_CONTRACT" },
        { "step": "SEND_APPROVED_REGISTRATION_MAIL" },
        { "step": "UPDATE_EXPIRY" },
        { "step": "NOTIFY_USERS" },
        { "step": "NOTIFY_REQUESTER_IF_PRESENT" }
      ],
      "to": "PENDING"
    },
    {
      "from": "PENDING",
      "on": "SIGNATURE_RECORDED",
      "steps": [
        { "step": "CREATE_INSTITUTION" },
        { "step": "CREATE_ONBOARDING" },
        { "step": "STORE_ACTIVATED_AT" },
        { "step": "CREATE_USERS" },
        { "step": "CREATE_TEST_PRODUCT_ONBOARDINGS" },
        { "step": "SEND_COMPLETION_MAIL" },
        { "step": "OVERRIDE_PENDING_ONBOARDINGS" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

`schemaVersion` identifies the document format. `definitionVersion` identifies a specific
business process. Step names come from the [catalog](WORKFLOW_DEFINITIONS.md#step-catalog),
not from Java class names. This example starts from the
[`FOR_APPROVE` definition](WORKFLOW_DEFINITIONS.md#for_approve) and adds one step. It needs no
conditions or optional steps.
The runner checkpoints individual recipients and test products inside composite activities.
`CREATE_TEST_PRODUCT_ONBOARDINGS` does nothing if the product has no test environments.
Two handlers must not copy the current code: `UPDATE_EXPIRY` changes only the expiry fields,
and `OVERRIDE_PENDING_ONBOARDINGS` uses the
[shared operation](ARCHITECTURE.md#effects-on-other-onboardings) for related onboardings.

`REQUESTING` is handled by the document gate before entry. The family requires a positive
approval and a valid signed document regardless of what the author puts in `steps`.
Rejection uses the common rejection handler and never runs the approval branch. Technical
failure and recovery are engine responsibilities, not editable transitions.

## 3. Validate and publish

1. Check that the tenant is valid and that the version does not exist yet.
2. Apply the [validation rules](WORKFLOW_DEFINITIONS.md#validation-before-publication). For
   example, they reject a direct `REQUEST` → `PENDING` shortcut in this family, or
   `CREATE_ONBOARDING` before `CREATE_INSTITUTION`.
3. Confirm that every deployed worker revision supports these handlers. Simulate the
   transitions with test doubles and review the plan difference: only the receipt is new.
   The generated diagram shows the path at a glance:

   ```mermaid
   stateDiagram-v2
       [*] --> REQUEST
       REQUEST --> TOBEVALIDATED: REQUEST_SUBMITTED (2 steps)
       TOBEVALIDATED --> PENDING: APPROVAL_RECORDED (6 steps)
       PENDING --> COMPLETED: SIGNATURE_RECORDED (7 steps)
       COMPLETED --> [*]
   ```

4. Publish the approved version with `POST /workflow-definitions` of `product`, sending the JSON
   above. Publication makes it readable; it does not route traffic. A version already published
   is refused with `409`. The answer lists the cases that the reviewer must confirm.

## 4. Activate for a single product

Bind it to a fictitious product in DEV with
`PUT /product/example-product/workflow-bindings/FOR_APPROVE`. The tenant is the one of the
operator who sends the request:

```json
{
  "definitionId": "approval-with-receipt",
  "definitionVersion": 1,
  "reason": "Receipt requested by the product team"
}
```

The normal [admission rules](../ONBOARDING_ADMISSION_RULES/REQUIREMENTS.md) still
run first. Only an allowed decision resolving to `FOR_APPROVE` for this product and tenant
selects the new binding. `onboarding-ms` pins the reference and engine when persisting
the onboarding. The worker reads that exact version on every subsequent event.

## 5. Verify and roll back

| Input or failure | Expected result |
|---|---|
| Submit a valid request | Receipt and approval request sent in order; status `TOBEVALIDATED`. No contract yet. |
| Redeliver the same command after the receipt checkpoint | Resume at the approval request. Do not send a second receipt. |
| Approval event without a recorded positive decision | No contract or status change. Record the rejected command. |
| Approve, then provide the expected signature | Two separate transitions: `PENDING`, then `COMPLETED`. |
| Reject instead of approving | `REJECTED`; apply the existing rejection email policy. |
| Change the binding while waiting for signature | The onboarding finishes with `approval-with-receipt` version 1. |
| Submit the same product under a different tenant | The AR binding cannot be selected. |

Restore the previous binding for **new onboardings only** if the rollout fails: send its version
again, or `DELETE` the binding to return to the plan in the code.
Keep version 1 and its handlers available for existing work. If the definition itself is
unsafe, pause affected executions for reviewed recovery rather than silently switching plans.
Any correction is a new immutable version.

## When configuration is not enough

These changes require code:

- a new domain event, public status, mandatory policy or external side effect;
- a new condition or decision, or an existing condition on a step that does not accept it;
- allowing another step to continue after a failure;
- a different contract template, email template rule or recipient, because
  [`workflowType` still decides them](WORKFLOW_DEFINITIONS.md#what-workflowtype-still-decides).

For a new event, condition or step, define its authorization, typed input/output, failure
classification and idempotency contract, add handler and compatibility tests, and deploy
support before publishing a dependent definition. Update API specifications and consumers if the public
contract changes. Never configure an arbitrary URL, script or Java method as a step.

[pt]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/workflow/WorkflowExecutorForApprovePt.java
[mail]: ../../../libs/selfcare-onboarding-activities/src/main/java/it/pagopa/selfcare/onboarding/service/impl/OnboardingServiceImpl.java
