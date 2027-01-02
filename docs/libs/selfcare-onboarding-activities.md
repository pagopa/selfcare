# selfcare-onboarding-activities

> Activities of the onboarding workflows (contracts, emails, institutions, users, delegations), shared by the two engines that run them.

| | |
|---|---|
| Path | `libs/selfcare-onboarding-activities` |
| Artifact | `it.pagopa.selfcare:selfcare-onboarding-activities:0.1.0` |
| Stack | Quarkus 3.5.1, blocking, classic REST client, Panache MongoDB |
| Used by | [onboarding-functions](../apps/onboarding-functions.md), [onboarding-worker](../apps/onboarding-worker.md) |

## Why it exists

During the [migration](../specs/business-processes-workflow/MIGRATION.md) an onboarding can be run by Durable Functions or by the worker, and both must have the same business effects. The code was moved here from `onboarding-functions`, in the same packages. When the Function App no longer runs workflows, the worker is the only user left and the library can be merged into it.

## What it provides

Package `it.pagopa.selfcare.onboarding`:

| Package | Content |
|---|---|
| `service` (+ `impl`) | `OnboardingService`, `CompletionService`, `NotificationService` (emails), `ContractService`, `DocumentService`, `ProductService`, `UserService`, `InstitutionService`, `OnboardingRepositoryService` |
| `entity`, `repository`, `mapper`, `dto`, `utils` | Model of `selcOnboarding.onboardings` and its mappings |
| `client` | Service token and tenant header of the outgoing calls, mapping of their errors |
| `config`, `context`, `storage` | Tenant context, tenant-aware Mongo client, mail and behaviour settings of each tenant, blob client |

REST clients are generated from the specs in `src/main/openapi/`. Defaults and variables are in `META-INF/microprofile-config.properties`: the application overrides them.

## Rules for the changes

- An activity can run more than once for the same onboarding: a repetition must not create a second institution, delegation, onboarding or user.
- Update the onboarding with conditional, field-level writes. The entity does not map every field written by the other services.
- The status updates only match onboardings run by Durable Functions: the worker writes the status by itself.
- `UncertainMailDeliveryException` means that an email may have been delivered: do not send it again.
- The emails sent by `user-ms` return `false` when they are refused. The Function ignores it, the worker raises an alert: neither stops the workflow.
- Do not log the message of a failed call: it contains the response body.

## Build and release

Built with the apps that use it (`--also-make`): it is not published. Its tests are in `apps/onboarding-functions`, next to the ones of the Function.

## References

- [Activity retries](../specs/business-processes-workflow/ARCHITECTURE.md#activity-retries)
