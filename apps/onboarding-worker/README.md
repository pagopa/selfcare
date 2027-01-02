# onboarding-worker

Runs the asynchronous part of the onboarding workflows: documents, emails, institutions, users,
delegations. It replaces the Durable Functions orchestration for the onboardings that
`onboarding-ms` assigns to it (`engine: WORKER`). The others stay on `onboarding-functions`.

The design is in [docs/specs/business-processes-workflow](../../docs/specs/business-processes-workflow/ARCHITECTURE.md).

## How it works

1. `onboarding-ms` saves a command on the onboarding (`pendingCommand`) and adds an execution to
   the `workflowExecutions` collection of the same tenant.
2. A worker claims a due execution with a lease, chooses the transition from the plan pinned on the
   onboarding and runs its steps, saving the result of each one.
3. The new status is written only if the onboarding still has the same command and revision.

The process keeps nothing in memory between two steps: after a stop, another replica continues from
the last saved step when the lease expires. Steps can run more than once, so every activity must be
safe to repeat. Emails are the exception: one with an unknown outcome is never sent again and opens
an incident.

The activities come from [selfcare-onboarding-activities](../../libs/selfcare-onboarding-activities),
shared with `onboarding-functions`. The definitions come from `product`, or from the Java plans in
[selfcare-workflow-sdk](../../libs/selfcare-workflow-sdk).

## Configuration

Tenants, service URLs, service tokens, mail and storage use the same variables as
`onboarding-functions`: see
[microprofile-config.properties](../../libs/selfcare-onboarding-activities/src/main/resources/META-INF/microprofile-config.properties).
The worker adds:

| Variable | Default | Meaning |
|---|---|---|
| `ONBOARDING_WORKER_PAUSED` | `true` | Nothing is claimed while it is `true`. Accepted work stays in the queue. |
| `ONBOARDING_WORKER_CONCURRENCY` | `4` | Executions run at the same time by one replica. |
| `ONBOARDING_WORKER_POLL_INTERVAL` | `1S` | Pause between two looks at an empty queue. |
| `ONBOARDING_WORKER_LEASE_DURATION` | `60S` | Time before another replica takes over from one that stopped. |
| `ONBOARDING_WORKER_RETRY_MAX_ATTEMPTS` | `5` | Attempts of each step before an incident. |
| `ONBOARDING_WORKER_AGGREGATE_BATCH_SIZE` | `5` | Aggregates processed together. |
| `ONBOARDING_WORKER_AGGREGATE_BATCH_DELAY` | `2S` | Pause between two batches. |
| `ONBOARDING_WORKER_LOG_LEVEL` | `INFO` | |

The other values are in
[WorkerConfig](src/main/java/it/pagopa/selfcare/onboarding/worker/config/WorkerConfig.java). The
container needs a termination grace period longer than `shutdown-grace` (25 seconds).

There is no HTTP API, only `/q/health`. Liveness fails when the queue has not been read for five
minutes. An unavailable database does not restart the container.

## Operations

- **Stop everything:** set `ONBOARDING_WORKER_PAUSED=true`. Running steps end, the rest waits.
- **Incidents:** the execution is `NEEDS_REVIEW` and, unless only an email is uncertain, the
  onboarding is `FAILED`. Operators act through the API of `onboarding-ms`.
- **Never** write on `workflowExecutions` by hand while a worker is running.

Alerts are based on these log events. They contain identifiers, codes and class names, never
messages of other services or personal data.

| `event=` | Level | Meaning |
|---|---|---|
| `incident_opened` | `ERROR` | An execution needs an operator. |
| `command_not_applied` | `ERROR` | A command is still pending but its execution has ended. |
| `optional_step_failed`, `child_failed` | `ERROR` | The workflow went on without a step or an aggregate. |
| `notification_failed` | `ERROR` | `user-ms` did not accept an email: the workflow went on and the recipient was not notified. |
| `worker_pass_failed` | `ERROR` | The worker could not work for a tenant and tries again. |
| `backlog` | `INFO` | Open executions by status and age of the oldest due one, every minute. |
| `recovered` | `WARN` | Something left halfway by a stopped process was completed. |
| `attempt_failed`, `lease_lost`, `lease_renewal_failed` | `WARN` | Expected during faults; many of them are a symptom. |

## Build and test

```bash
mvn --projects :onboarding-worker --also-make verify
```

The tests need Docker: they start MongoDB with Testcontainers and replace only the calls to other
services. The equivalence with the current orchestrator is checked by
`WorkflowPlansEquivalenceTest` in `onboarding-functions` and by `WorkflowFamiliesTest` here.

Quarkus stays on the version of `selfcare-onboarding-activities`, which `onboarding-functions` uses
too. Upgrade them together when the Function no longer runs the workflows.
