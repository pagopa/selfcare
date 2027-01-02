# BUSINESS_PROCESSES_WORKFLOW — Workflow definitions

**Status: [implemented](IMPLEMENTATION.md), no definition is published.** This page describes the
JSON format of phase 2 of the [architecture](ARCHITECTURE.md) and uses it to express all
[16 current workflows](CURRENT_WORKFLOWS.md). To create a new one, follow
[adding a workflow](ADDING_A_WORKFLOW.md).

The first version of the format had only statuses, three events and an ordered list of steps.
It could express 8 of the 16 workflows. The other eight need these additions:

| Addition | Needed by |
|---|---|
| Event for work that waits for neither approval nor signature | `CONFIRMATION`, `CONFIRMATION_AGGREGATE`, `IMPORT`, `IMPORT_AGGREGATION`, `INCREMENT_REGISTRATION_AGGREGATOR`, `USERS_PG` |
| Condition on a transition | `CONTRACT_WITH_COUNTERSIGNATURE` |
| Condition on a step | `CONFIRMATION`, `IMPORT` |
| Step that may fail without stopping the transition | `FOR_APPROVE_GPU` |

The format stays closed. Events, conditions and steps are names registered in code. A
definition cannot contain expressions, scripts, URLs or Java class names. A workflow that
needs a name missing from this page [requires a code change](ADDING_A_WORKFLOW.md#when-configuration-is-not-enough).

## Format

| Field | Rule |
|---|---|
| `schemaVersion` | Version of this format. The value is `1`. |
| `tenantId`, `definitionId`, `definitionVersion` | Identify one immutable definition. |
| `workflowType` | Domain family. It selects the [mandatory rules](#family-rules) and the [behavior kept in code](#what-workflowtype-still-decides). |
| `entryStates` | Statuses in which an onboarding of this family can be created: `REQUEST`, `PENDING` or both. |
| `transitions[].from`, `on` | Current status and the event that starts the transition. Exactly one event per transition. |
| `transitions[].when` | Optional. Outcome of a [decision](#conditions-on-a-transition). |
| `transitions[].steps` | Ordered steps. Each is an object with the `step` name and, where needed, its options. |
| `transitions[].to` | Status set after the last step. It can equal `from`. |

A step is always an object, even without options, so that it can be
[stored and queried in MongoDB](#storage-in-mongodb). `when` and `onFailure` are optional:

```json
{ "step": "SEND_COMPLETION_MAIL", "when": "IMPORT_MAIL_REQUESTED" }
```

## Storage in MongoDB

JSON is the only source of a workflow. `product` stores each version as one document in the
`selcProduct.workflowDefinitions` collection:

| Aspect | Rule |
|---|---|
| Content | Store the JSON as a native document, not as a string, so that its fields can be queried. Diagrams are [generated from it](#diagram-for-reviewers) and never stored as a source. |
| `_id` | `tenantId:definitionId:definitionVersion`, for example `AR:approval-with-receipt:1`. `product` builds it. A second insert of the same version fails. |
| Publication | Insert the document once, after validation and approval. Never update or replace it: a correction is a new version. Drafts stay outside this collection. `publication` records who published it and when. |
| Reads | The worker asks `product` for the exact pinned version, which is a lookup by `_id`. No other index is needed at first. |
| Validation | `product` applies the [rules below](#validation-before-publication) before the insert. Cosmos DB for MongoDB [does not support `$jsonSchema`][cosmos-70], so the database cannot do it. |
| PNPG | The collection has no Terraform lock, like `workflowExecutions`, because of [R10](DESIGN_REVIEW.md#should-change-before-rollout). |

**Why every step is an object.** If an array mixes strings and objects, the MongoDB Java
driver cannot map it to a typed list, and a query on `transitions.steps.step` misses the
strings without an error. With objects only, this query finds every definition that uses a step,
for example before changing or removing its handler:

```javascript
db.workflowDefinitions.find({ "transitions.steps.step": "BUILD_CONTRACT" })
```

## Events

| Event | Recorded when |
|---|---|
| `REQUEST_SUBMITTED` | The onboarding is in `REQUEST`, either from creation or after the mandatory documents requested in `REQUESTING`. |
| `PROCESSING_REQUESTED` | The onboarding is created directly in `PENDING`: PG completion, import, aggregator increment, `USERS_PG` or child of an aggregation. |
| `APPROVAL_RECORDED` | `approve` has recorded a positive decision. |
| `SIGNATURE_RECORDED` | `onboarding-ms` has accepted and stored the signed contract through `complete`, `completeOnboardingUsers` or `completeWithoutSignatureVerification`. The last one skips signature verification, as today. |

`PROCESSING_REQUESTED` completes an onboarding without a human decision, so it must not become
a way around approval or signature:

- It is accepted only as the **first command** of an onboarding created in `PENDING` by an
  operation that allows it. `onboarding-ms` records it, or the worker for child onboardings.
- Only the families listed in the [family rules](#family-rules) can declare it.

Rejection, deletion and the `REQUESTING` document check stay outside definitions.

## Conditions

### Conditions on a transition

`when` names one outcome of a decision implemented in code. A decision returns **exactly one**
outcome. Transitions with the same `from` and `on` must use different outcomes of the same
decision, so two of them can never match together.

There is one decision today, the **signing decision**. It reads the latest document and the
signing configuration of the product. Let `s = signingStep`, `n = requiredSignatures` (both
default to 1) and `m` = number of managing institutions.

| Outcome | Condition |
|---|---|
| `MORE_SIGNATURES_REQUIRED` | `s < n - m` |
| `MANAGING_INSTITUTION_NEXT` | `n - m <= s < n` |
| `ALL_SIGNATURES_COLLECTED` | `s >= n` |

A definition can leave an outcome without a transition. Publication lists it for the reviewer.
If it occurs at runtime, the execution fails with an alert instead of waiting silently.

### Conditions on a step

If the condition is false, the step is recorded as `SKIPPED` and the next one runs.

| Condition | True when | Allowed on |
|---|---|---|
| `INSTITUTION_IS_NOT_PG` | The institution type is not `PG`. | `BUILD_CONTRACT`, `SAVE_TOKEN_WITH_CONTRACT` |
| `IMPORT_MAIL_REQUESTED` | `sendMailForImport` is `true`. | `SEND_COMPLETION_MAIL` |

The worker evaluates every condition before the first step and saves the results. A retry
uses the saved results. A condition therefore cannot depend on the output of an earlier step.

## Optional steps

By default, a step that fails permanently or exhausts its retries stops the transition.
With `"onFailure": "CONTINUE"` the failure is recorded, raises an alert and the next step runs.

The catalog decides which steps accept this option. Today it is only `BUILD_ATTACHMENTS`.
Steps that create institutions, users or contracts never accept it.

## Step catalog

**Needs** lists values that must already exist. **Produces** lists values available to later
steps. Every step can also read the onboarding. Names in parentheses are the
[current activities][activities].

### Documents and email

| Step | Needs | Produces | Behavior |
|---|---|---|---|
| `CREATE_AGGREGATES_CSV` (`CreateAggregatesCsv`) | — | — | Generate the file listing the aggregates. |
| `BUILD_ATTACHMENTS` (`BuildAttachmentAndSaveTokens`) | — | — | Select the product templates that match workflow type and status. For each one, build the attachment and save its token. |
| `BUILD_CONTRACT` (`BuildContract`) | — | `contract` | Build the contract PDF. |
| `SAVE_TOKEN_WITH_CONTRACT` (`SaveTokenWithContract`) | `contract` | `contractToken` | Save the document record for the contract. |
| `SEND_CONTRACT_MAIL` (`SendMailRegistrationForContract`) | `contractToken` | — | Ask the institution to sign. |
| `SEND_APPROVED_REGISTRATION_MAIL` (`SendMailRegistrationForContractWhenApprove`) | `contractToken` | — | Ask the institution to sign after an approval. |
| `SEND_REGISTRATION_RECEIPT` (`SendMailRegistrationRequest`) | — | — | Confirm to the institution that the request was received. |
| `SEND_APPROVAL_REQUEST` (`SendMailOnboardingApprove`) | — | — | Ask the approver for a decision. |
| `SEND_PT_APPROVAL_REQUEST` (`SendMailRegistrationApprove`) | — | — | Ask the approver for a decision on a technology partner. |
| `NOTIFY_USERS` (`SendMailRegistrationForUser`) | — | — | One email per user. |
| `NOTIFY_REQUESTER_IF_PRESENT` (`SendMailRegistrationForUserRequester`) | — | — | Does nothing if the requester has no `userMailUuid`. |
| `NOTIFY_MANAGING_INSTITUTION` (`SendMailNotificationManagingInstitution`) | — | — | Find the managing institution for signing step `s + 1` and its users, then send one email each. |
| `SEND_COMPLETION_MAIL` (`SendMailCompletion`) | — | — | Does nothing if the institution has no digital address. |

`user-ms` sends the emails of the three `NOTIFY_*` steps. If it refuses one, the workflow continues and
an alert is raised.

### Domain changes

| Step | Needs | Produces | Behavior |
|---|---|---|---|
| `CREATE_INSTITUTION` (`CreateInstitution`) | — | `institutionId` | Find or create the institution. |
| `RESOLVE_AGGREGATOR_INSTITUTION` (`ResolveAggregatorInstitutionId`) | — | `institutionId` | Find the existing aggregator. Fail if it is missing. |
| `CREATE_ONBOARDING` (`CreateOnboarding`) | `institutionId` | — | Record the product onboarding on the institution. |
| `CREATE_DELEGATION` (`CreateDelegation`) | `institutionId` | `delegationId` | Link the aggregate to its aggregator. |
| `CREATE_USERS` (`CreateUsers`) | `institutionId` | — | Also needs `delegationId` for an aggregate, and wherever the transition creates a delegation: the users keep a reference to it. |
| `CREATE_AGGREGATE_USERS` (`RetrieveAggregates`, `CreateUsers`) | `institutionId` | — | Create the users on every delegating institution. All must succeed. |
| `SYNC_PRODUCT_USERS` (`SyncProductUsers`) | `institutionId` | — | Update the users of the product after a contract update. |
| `PROCESS_AGGREGATES` (`OnboardingsAggregateBatch`) | `institutionId` | — | Create one child onboarding per aggregate, in batches. A failed child does not stop the parent. |
| `CREATE_TEST_PRODUCT_ONBOARDINGS` (`CreateOnboarding`, `CreateUsers`) | `institutionId` | — | Repeat onboarding and users for each test product. All must succeed. Does nothing if there are none. |
| `STORE_ACTIVATED_AT` (`StoreOnboardingActivatedAt`) | — | `activatedAt` | Save the activation date. |
| `UPDATE_EXPIRY` (`UpdateOnboardingExpiringDate`) | — | — | Restart the expiry period. |
| `ACTIVATE_CONTRACT` (`ActivateContract`) | — | — | Make the updated contract the active one. |
| `CLEAR_CONTRACT_UPDATE_FLAG` (`ClearContractUpdateRequired`) | `activatedAt` | — | Clear the flag on the referenced onboarding. |
| `OVERRIDE_PENDING_ONBOARDINGS` (`OverridePendingOnboardings`) | — | — | Close related open requests through the [shared operation](ARCHITECTURE.md#effects-on-other-onboardings). |

For `USERS`, `USERS_EA`, `USERS_PG` and `CONTRACT_UPDATE`, `institutionId` is already stored:
`onboarding-ms` copies the institution from the referenced onboarding.

`PROCESS_AGGREGATES` skips an aggregate if its delegation already exists or the lookup fails.
Each child has its own `CONFIRMATION_AGGREGATE` definition and starts with
`PROCESSING_REQUESTED`. Whether a composite step tolerates failures is a property of the
handler, not of the definition.

`RejectOutdatedOnboardings` is not in the catalog, because
[no workflow runs it today](CURRENT_WORKFLOWS.md#common-outcomes-and-boundaries).

### Step names are contracts

A pinned definition runs on the code deployed today, not on the code that existed when it was
published. A step name therefore guarantees its inputs, outputs and business effect.

- **A fix that keeps this contract** can reuse the name.
- **Any other change** needs a new name, for example `BUILD_CONTRACT_V2`, and a new definition
  version. Keep the old handler until no onboarding or permitted replay needs it.

## What `workflowType` still decides

A definition chooses **which** steps run and in what order. The family still chooses how some
of them behave, so a variant inherits the following from its `workflowType`:

| Family group | Contract template |
|---|---|
| `CONTRACT_REGISTRATION`, `CONTRACT_WITH_COUNTERSIGNATURE`, `FOR_APPROVE`, `FOR_APPROVE_GPU`, `FOR_APPROVE_PT`, `CONFIRMATION`, `CONFIRMATION_AGGREGATE`, `IMPORT`, `IMPORT_AGGREGATION`, `CONTRACT_UPDATE` | `INSTITUTION` |
| `CONTRACT_REGISTRATION_AGGREGATOR`, `CONFIRMATION_AGGREGATOR`, `INCREMENT_REGISTRATION_AGGREGATOR` | `INSTITUTION_AGGREGATOR` |
| `USERS`, `USERS_PG` | `USER` |
| `USERS_EA` | `USER_AGGREGATOR` |

- **Email templates and links** follow the family. `CONTRACT_UPDATE` has its own. A product can
  override templates by institution type, workflow type and status through `emailTemplates`.
- **Completion email recipients.** `CONTRACT_UPDATE` writes only to the digital address of
  the institution.
- **User creation** marks users to be added on aggregates for the aggregator families and
  `IMPORT_AGGREGATION`, except for `prod-pn`.
- **Override** uses a different search for `CONTRACT_UPDATE`.

Retry limits, backoff, batch size, `FAILED`, mandatory approval and the rejection email are
also outside definitions.

## Validation before publication

Reject a definition that breaks any of these rules:

1. **Known names.** Every field, status, event, condition and step is registered and supported
   by all running worker revisions. An event is accepted only in the statuses where it can
   happen. The ID is made of lowercase words separated by hyphens. A definition has at most 20
   transitions, 30 steps for each of them and 64 KB.
2. **Entry.** Each entry status has a transition for its first event: `REQUEST_SUBMITTED` for
   `REQUEST`, `PROCESSING_REQUESTED` for `PENDING`.
3. **One match.** At most one transition for each `from` and `on`, or several with different
   outcomes of the same decision.
4. **Reachable.** Every `from` can be reached from an entry status. `COMPLETED` can be reached from
   every point where an onboarding can be, and has no outgoing transitions. Only a signature can be
   recorded more than once: a path cannot go back to the request or to a second approval.
5. **No empty shortcuts.** `steps` can be empty only if `to` equals `from`.
6. **Inputs available.** Each value a step needs is already stored or is produced earlier in the
   same transition. The output of a conditional step is available only to steps with the same
   condition. The output of a step with `onFailure` is never available.
7. **Allowed options.** `when` and `onFailure` appear only on steps that accept them.
8. **Family rules.** The definition respects the table below. Steps that activate the onboarding
   (institution, users, delegations, `STORE_ACTIVATED_AT`, completion email and similar) are
   accepted only in a transition to `COMPLETED`. Where approval is required, no contract is built
   or sent before it. With a signing decision, only `ALL_SIGNATURES_COLLECTED` counts as the
   signature required to complete.
9. **No repetition.** A step appears once in each transition.

### Diagram for reviewers

Validation also generates a state diagram from the JSON: statuses as nodes, events and
decision outcomes as arrows. It is never edited by hand, so it cannot differ from the
definition. The [worked example](ADDING_A_WORKFLOW.md#3-validate-and-publish) shows one.

### Family rules

| Family | Required before `COMPLETED` | `PROCESSING_REQUESTED` |
|---|---|---|
| `CONTRACT_REGISTRATION`, `CONTRACT_REGISTRATION_AGGREGATOR`, `CONFIRMATION_AGGREGATOR`, `USERS`, `USERS_EA`, `CONTRACT_UPDATE` | Signature | Forbidden |
| `CONTRACT_WITH_COUNTERSIGNATURE` | Signing decision on every signature, completion only with `ALL_SIGNATURES_COLLECTED` | Forbidden |
| `FOR_APPROVE`, `FOR_APPROVE_GPU` | Approval, then signature | Forbidden |
| `FOR_APPROVE_PT` | Approval | Forbidden |
| `CONFIRMATION` | Signature, unless created in `PENDING` | Allowed |
| `CONFIRMATION_AGGREGATE`, `IMPORT`, `IMPORT_AGGREGATION`, `INCREMENT_REGISTRATION_AGGREGATOR`, `USERS_PG` | — | Required |

Validation cannot tell whether a missing step is intended. The reviewer compares each new
version with the previous one before publication.

## The 16 definitions

Each block omits `schemaVersion`, `tenantId`, `definitionId` and `definitionVersion`, which a
published document must include. The [worked example](ADDING_A_WORKFLOW.md#2-draft-an-immutable-definition)
shows a complete document.

### Registration, approval and signatures

#### `CONTRACT_REGISTRATION`

```json
{
  "workflowType": "CONTRACT_REGISTRATION",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "BUILD_CONTRACT" },
        { "step": "SAVE_TOKEN_WITH_CONTRACT" },
        { "step": "SEND_CONTRACT_MAIL" },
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

#### `CONTRACT_WITH_COUNTERSIGNATURE`

Each signature is a new event, even when the status does not change. `PENDING` has no
transition for `ALL_SIGNATURES_COLLECTED`, and `PENDING_IN_REVIEW` has none for
`MORE_SIGNATURES_REQUIRED`. See [differences](#differences-from-the-current-code).

```json
{
  "workflowType": "CONTRACT_WITH_COUNTERSIGNATURE",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "BUILD_CONTRACT" },
        { "step": "SAVE_TOKEN_WITH_CONTRACT" },
        { "step": "SEND_CONTRACT_MAIL" },
        { "step": "NOTIFY_USERS" },
        { "step": "NOTIFY_REQUESTER_IF_PRESENT" }
      ],
      "to": "PENDING"
    },
    {
      "from": "PENDING",
      "on": "SIGNATURE_RECORDED",
      "when": "MORE_SIGNATURES_REQUIRED",
      "steps": [],
      "to": "PENDING"
    },
    {
      "from": "PENDING",
      "on": "SIGNATURE_RECORDED",
      "when": "MANAGING_INSTITUTION_NEXT",
      "steps": [{ "step": "NOTIFY_MANAGING_INSTITUTION" }],
      "to": "PENDING_IN_REVIEW"
    },
    {
      "from": "PENDING_IN_REVIEW",
      "on": "SIGNATURE_RECORDED",
      "when": "MANAGING_INSTITUTION_NEXT",
      "steps": [{ "step": "NOTIFY_MANAGING_INSTITUTION" }],
      "to": "PENDING_IN_REVIEW"
    },
    {
      "from": "PENDING_IN_REVIEW",
      "on": "SIGNATURE_RECORDED",
      "when": "ALL_SIGNATURES_COLLECTED",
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

#### `FOR_APPROVE`

```json
{
  "workflowType": "FOR_APPROVE",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [{ "step": "SEND_APPROVAL_REQUEST" }],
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

#### `FOR_APPROVE_GPU`

Same as `FOR_APPROVE`, with the attachments first. They come before the email so that the
approver is not contacted before the attachments are ready or have failed.

```json
{
  "workflowType": "FOR_APPROVE_GPU",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "BUILD_ATTACHMENTS", "onFailure": "CONTINUE" },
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

#### `FOR_APPROVE_PT`

The approval completes the onboarding. There is no contract to sign.

```json
{
  "workflowType": "FOR_APPROVE_PT",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "SEND_REGISTRATION_RECEIPT" },
        { "step": "SEND_PT_APPROVAL_REQUEST" }
      ],
      "to": "TOBEVALIDATED"
    },
    {
      "from": "TOBEVALIDATED",
      "on": "APPROVAL_RECORDED",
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

#### `CONFIRMATION`

Two entry statuses. PG completion starts in `PENDING` and completes at once. A request that
starts in `REQUEST` waits in `PENDING` for the signed contract.

```json
{
  "workflowType": "CONFIRMATION",
  "entryStates": ["REQUEST", "PENDING"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "BUILD_CONTRACT", "when": "INSTITUTION_IS_NOT_PG" },
        { "step": "SAVE_TOKEN_WITH_CONTRACT", "when": "INSTITUTION_IS_NOT_PG" }
      ],
      "to": "PENDING"
    },
    {
      "from": "PENDING",
      "on": "PROCESSING_REQUESTED",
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

### Aggregations and imports

#### `CONTRACT_REGISTRATION_AGGREGATOR`

```json
{
  "workflowType": "CONTRACT_REGISTRATION_AGGREGATOR",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "CREATE_AGGREGATES_CSV" },
        { "step": "BUILD_CONTRACT" },
        { "step": "SAVE_TOKEN_WITH_CONTRACT" },
        { "step": "SEND_CONTRACT_MAIL" },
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
        { "step": "PROCESS_AGGREGATES" },
        { "step": "CREATE_USERS" },
        { "step": "SEND_COMPLETION_MAIL" },
        { "step": "OVERRIDE_PENDING_ONBOARDINGS" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

#### `CONFIRMATION_AGGREGATOR`

```json
{
  "workflowType": "CONFIRMATION_AGGREGATOR",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "CREATE_AGGREGATES_CSV" },
        { "step": "BUILD_CONTRACT" },
        { "step": "SAVE_TOKEN_WITH_CONTRACT" }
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
        { "step": "PROCESS_AGGREGATES" },
        { "step": "CREATE_USERS" },
        { "step": "SEND_COMPLETION_MAIL" },
        { "step": "OVERRIDE_PENDING_ONBOARDINGS" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

#### `CONFIRMATION_AGGREGATE`

The child created by `PROCESS_AGGREGATES`. As today, the test products do not receive
`delegationId`.

```json
{
  "workflowType": "CONFIRMATION_AGGREGATE",
  "entryStates": ["PENDING"],
  "transitions": [
    {
      "from": "PENDING",
      "on": "PROCESSING_REQUESTED",
      "steps": [
        { "step": "CREATE_INSTITUTION" },
        { "step": "CREATE_ONBOARDING" },
        { "step": "CREATE_DELEGATION" },
        { "step": "CREATE_USERS" },
        { "step": "STORE_ACTIVATED_AT" },
        { "step": "CREATE_TEST_PRODUCT_ONBOARDINGS" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

#### `INCREMENT_REGISTRATION_AGGREGATOR`

```json
{
  "workflowType": "INCREMENT_REGISTRATION_AGGREGATOR",
  "entryStates": ["PENDING"],
  "transitions": [
    {
      "from": "PENDING",
      "on": "PROCESSING_REQUESTED",
      "steps": [
        { "step": "RESOLVE_AGGREGATOR_INSTITUTION" },
        { "step": "PROCESS_AGGREGATES" },
        { "step": "CREATE_USERS" },
        { "step": "STORE_ACTIVATED_AT" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

#### `IMPORT`

```json
{
  "workflowType": "IMPORT",
  "entryStates": ["PENDING"],
  "transitions": [
    {
      "from": "PENDING",
      "on": "PROCESSING_REQUESTED",
      "steps": [
        { "step": "CREATE_INSTITUTION" },
        { "step": "CREATE_ONBOARDING" },
        { "step": "STORE_ACTIVATED_AT" },
        { "step": "CREATE_USERS" },
        { "step": "SEND_COMPLETION_MAIL", "when": "IMPORT_MAIL_REQUESTED" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

#### `IMPORT_AGGREGATION`

The completion email does not depend on `sendMailForImport`, and related requests are not
overridden.

```json
{
  "workflowType": "IMPORT_AGGREGATION",
  "entryStates": ["PENDING"],
  "transitions": [
    {
      "from": "PENDING",
      "on": "PROCESSING_REQUESTED",
      "steps": [
        { "step": "CREATE_INSTITUTION" },
        { "step": "CREATE_ONBOARDING" },
        { "step": "STORE_ACTIVATED_AT" },
        { "step": "PROCESS_AGGREGATES" },
        { "step": "CREATE_USERS" },
        { "step": "SEND_COMPLETION_MAIL" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

### Users and contract updates

#### `USERS`

```json
{
  "workflowType": "USERS",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "BUILD_CONTRACT" },
        { "step": "SAVE_TOKEN_WITH_CONTRACT" },
        { "step": "SEND_CONTRACT_MAIL" }
      ],
      "to": "PENDING"
    },
    {
      "from": "PENDING",
      "on": "SIGNATURE_RECORDED",
      "steps": [
        { "step": "CREATE_USERS" },
        { "step": "STORE_ACTIVATED_AT" },
        { "step": "SEND_COMPLETION_MAIL" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

#### `USERS_EA`

```json
{
  "workflowType": "USERS_EA",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "BUILD_CONTRACT" },
        { "step": "SAVE_TOKEN_WITH_CONTRACT" },
        { "step": "SEND_CONTRACT_MAIL" }
      ],
      "to": "PENDING"
    },
    {
      "from": "PENDING",
      "on": "SIGNATURE_RECORDED",
      "steps": [
        { "step": "CREATE_USERS" },
        { "step": "CREATE_AGGREGATE_USERS" },
        { "step": "STORE_ACTIVATED_AT" },
        { "step": "SEND_COMPLETION_MAIL" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

#### `USERS_PG`

```json
{
  "workflowType": "USERS_PG",
  "entryStates": ["PENDING"],
  "transitions": [
    {
      "from": "PENDING",
      "on": "PROCESSING_REQUESTED",
      "steps": [
        { "step": "CREATE_USERS" },
        { "step": "STORE_ACTIVATED_AT" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

#### `CONTRACT_UPDATE`

```json
{
  "workflowType": "CONTRACT_UPDATE",
  "entryStates": ["REQUEST"],
  "transitions": [
    {
      "from": "REQUEST",
      "on": "REQUEST_SUBMITTED",
      "steps": [
        { "step": "BUILD_CONTRACT" },
        { "step": "SAVE_TOKEN_WITH_CONTRACT" },
        { "step": "SEND_CONTRACT_MAIL" }
      ],
      "to": "PENDING"
    },
    {
      "from": "PENDING",
      "on": "SIGNATURE_RECORDED",
      "steps": [
        { "step": "SYNC_PRODUCT_USERS" },
        { "step": "STORE_ACTIVATED_AT" },
        { "step": "ACTIVATE_CONTRACT" },
        { "step": "SEND_COMPLETION_MAIL" },
        { "step": "OVERRIDE_PENDING_ONBOARDINGS" },
        { "step": "CLEAR_CONTRACT_UPDATE_FLAG" }
      ],
      "to": "COMPLETED"
    }
  ]
}
```

## Differences from the current code

The definitions reproduce the current order of activities. Behavior differs in these cases:

| Workflow | Today | With the definition |
|---|---|---|
| `FOR_APPROVE_GPU` | Attachments and approval email run at the same time. A failed attachment does not stop the onboarding. | The email waits until the attachments finish or exhaust their retries. A failure still does not stop the onboarding, but it raises an alert. With the default retry settings, one failing activity delays the email by about 13 minutes. |
| Every workflow with a `NOTIFY_*` step | If `user-ms` refuses the email, the error is only logged. | It also raises an alert. The workflow continues in both cases. |
| `CONTRACT_WITH_COUNTERSIGNATURE` | All signatures present while still in `PENDING`: the managing institution is normally not found and the status stays unchanged, with no recorded outcome. | The execution fails with an alert. |
| `CONTRACT_WITH_COUNTERSIGNATURE` | Too few signatures while in `PENDING_IN_REVIEW`: the next managing institution is notified. | The execution fails with an alert. This is expected only if the signing configuration changes during the process. |
| `INCREMENT_REGISTRATION_AGGREGATOR` | User creation does not receive the resolved institution ID. For a product without a parent, the request is expected to be rejected. See [R12](DESIGN_REVIEW.md#should-change-before-rollout). | User creation receives the ID. |
| `INCREMENT_REGISTRATION_AGGREGATOR` | If the aggregator is not found, a warning is logged and processing continues. | The step fails. |
| `INCREMENT_REGISTRATION_AGGREGATOR` | The executor has a branch for `REQUEST`, but `onboarding-ms` creates this type only in `PENDING`. | The branch is omitted. The [migration baseline](MIGRATION.md#2-prepare-and-prove-compatibility) must confirm that no such record exists. |

To keep an approval request from being sent when attachments fail, remove `onFailure` from
`BUILD_ATTACHMENTS`. This is one of the [decisions to confirm](DESIGN_REVIEW.md#decisions-to-confirm).

Sources: [executors][workflows], [shared methods][executor], [activity names][activities],
[onboarding-ms persistence][persistence].

[workflows]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/workflow/
[executor]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/workflow/WorkflowExecutor.java
[activities]: ../../../apps/onboarding-functions/src/main/java/it/pagopa/selfcare/onboarding/functions/utils/ActivityName.java
[persistence]: ../../../apps/onboarding-ms/src/main/java/it/pagopa/selfcare/onboarding/service/helper/OnboardingPersistenceHelper.java
[cosmos-70]: https://learn.microsoft.com/azure/cosmos-db/mongodb/feature-support-70
