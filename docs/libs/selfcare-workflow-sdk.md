# selfcare-workflow-sdk

> Model of the onboarding workflow definitions, with their validation, and contract between the services that create and run the executions.

| | |
|---|---|
| Path | `libs/selfcare-workflow-sdk` |
| Artifact | `it.pagopa.selfcare:selfcare-workflow-sdk:0.1.0` |
| Stack | Plain Java 17 and Jackson: no framework, so that apps on different Quarkus versions can use it |
| Used by | [product](../apps/product.md), [onboarding-ms](../apps/onboarding-ms.md), [onboarding-worker](../apps/onboarding-worker.md), [selfcare-onboarding-activities](selfcare-onboarding-activities.md) |

## What it provides

| Package | Content |
|---|---|
| `definition` | `WorkflowDefinition` and its parts, the closed step catalogue (`StepCode`), the 16 `WorkflowFamily` with their rules, `WorkflowDefinitionJson` (strict reader and writer), `WorkflowDefinitionValidator` |
| `plan` | `JavaWorkflowPlans` (plans in the code, version 1), `BundledDefinitions` (same workflows as JSON, in `workflow-definitions/`), `TransitionResolver` |
| `execution` | Names and values written on MongoDB by one service and read by another: `WorkflowFields`, `ExecutionFields`, `WorkflowIds`, `CommandEvent`, `ExecutionStatus`, `IncidentCause`, `WorkflowEngine` |

The names in `execution` are stored: changing one needs a migration of the data.

A published plan version must stay available as long as an onboarding refers to it. Change a workflow by adding a version, never by editing one. Changing what a `StepCode` does needs a new constant.

## Usage

```java
WorkflowDefinition definition = WorkflowDefinitionJson.read(json);
List<String> warnings = WorkflowDefinitionValidator.validate(definition);
```

A definition that breaks a rule is refused with `InvalidWorkflowDefinitionException`, which lists all
the violations. The warnings are cases that are allowed, but that a reviewer must confirm.

See [adding a workflow](../specs/business-processes-workflow/ADDING_A_WORKFLOW.md).

## Build and release

Built with the apps that use it (`--also-make`): it is not published. The PR checks of `product`, `onboarding-ms`, `onboarding-functions` and `onboarding-worker` also run when it changes.

## References

- [Definition format, step catalogue and rules](../specs/business-processes-workflow/WORKFLOW_DEFINITIONS.md)
- [Architecture](../specs/business-processes-workflow/ARCHITECTURE.md)
