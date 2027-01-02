# BUSINESS_PROCESSES_WORKFLOW — Comparison with workflow engines

**Can the proposal follow Camunda or Temporal?** Yes. It already used several of their ideas,
and this comparison added six more. We do not propose to adopt either product now.

One ready-made alternative deserves a test before we build the worker: Microsoft's
[Durable Task SDK](#should-we-use-a-product-instead), which no longer needs Azure Functions.

The comparison is based on the official documentation, read in December 2026. No product was
installed or load tested, and costs were not estimated.

## Ideas already shared

| Need | Camunda 8 | Temporal | This proposal |
|---|---|---|---|
| Give a step to one worker at a time | [Job][c-jobs] with a timeout, then reassigned | Activity task with a [timeout][t-timeouts] | Lease with expiry and generation |
| Receive an event only once | [Message][c-messages] with a correlation key and optional ID | [Signal or Update][t-messages] | Command with a unique `commandId` |
| Keep running processes stable | A running instance [keeps its version][c-versions] | [Pinned][t-versions] workflow version | Definition ID and version pinned on the onboarding |
| Survive a crash | State saved by the engine | [Event History][t-events] | Outcome saved after each step |
| Repeat a step safely | Handlers can run more than once | Activities should be [idempotent][t-activity] | [Rule for each activity](ARCHITECTURE.md#activity-retries) |
| Wait briefly for a result | — | Update, where the sender can wait | Bounded wait, then the work continues |

## Ideas we add

| Addition | Inspired by | What it solves here |
|---|---|---|
| **Timeout for each step** | Temporal: a [start-to-close timeout][t-timeouts] for every activity | A lease only detects a dead worker. It does not stop waiting for a call that never returns. |
| **Declared retry policy** | Temporal [retry policy][t-retry]: intervals, attempts, non-retryable errors | Today every activity shares one global setting. |
| **Limit on crashes** | Our own rule. In Camunda, a job timeout [does not consume retries][c-jobs]. | A step that crashes the worker would otherwise be picked up again forever. |
| **[Incidents](ARCHITECTURE.md#incidents)** | Camunda [incidents][c-incidents]: stop, fix, resume from the same point | Support can resume a failed onboarding without repeating completed steps. |
| **History of attempts** | Temporal [Event History][t-events] | Support sees what was attempted and when. We never replay it to rebuild state. |
| **[Step names as contracts](WORKFLOW_DEFINITIONS.md#step-names-are-contracts)** | Camunda: old instances [use the new code][c-versions] behind the same reference | A pinned definition could otherwise change behavior after a deployment. |

Two smaller practices also carry over. We measure how long ready work waits before a worker
takes it, as Temporal [recommends][t-timeouts]. We also generate a
[diagram from each definition](WORKFLOW_DEFINITIONS.md#diagram-for-reviewers), which gives
reviewers the main benefit of BPMN without a visual editor.

## Ideas we leave out

| Idea | Why |
|---|---|
| Rebuilding state by replaying code | It requires deterministic code and care with every change. Our transitions are short lists of steps, so saved outcomes are enough. |
| One instance alive for the whole onboarding | The onboarding already records what it is waiting for. A process that waits weeks for a signature would duplicate that state. |
| BPMN files and expression languages | They allow far more than the 16 workflows need, and would let configuration contain logic. Our definitions are JSON documents with a [closed catalog](WORKFLOW_DEFINITIONS.md#step-catalog), [stored as they are in MongoDB](WORKFLOW_DEFINITIONS.md#storage-in-mongodb). |
| Moving running instances to a new version | An onboarding finishes with the version it started with. |

## Should we use a product instead?

| Option | What we would gain | What it requires | Position |
|---|---|---|---|
| **Durable Task SDK on Container Apps** | [Java support is generally available][ms-aca]. State, retries, dashboard and scaling are provided. The executors already use `com.microsoft.durabletask` types, so less code changes. | A new managed service, [Durable Task Scheduler][ms-dts], in each environment. Orchestrators must stay deterministic. Step inputs and outputs are stored in the service, up to 1 MB each. Recovery in another region is [in preview][ms-dr] and needs two Dedicated schedulers. | **Closest alternative. Test it on the pilot before building the worker.** |
| **Temporal** | Mature retries, timers, versioning and history. | Self-hosting needs [Cassandra, MySQL or PostgreSQL][t-storage]. Our Terraform defines none of them. | Not now |
| **Camunda 8** | BPMN models, human tasks and an operations console. | Self-managed production use [requires an Enterprise license][c-license]. It also needs its own cluster and [secondary storage][c-storage]: Elasticsearch, OpenSearch or a relational database. | Not now |
| **Own worker on MongoDB** | No new service. Execution data stays next to the onboarding, for both tenants. | We build, test and operate leases, retries and recovery. | **Baseline of this proposal** |

The managed cloud versions of Temporal and Camunda were not evaluated. They would need a
supplier, cost and personal data assessment first.

### Test before building the worker

Implement `USERS_PG` with the Durable Task SDK in a time-boxed test and check:

1. **Lost starts.** What happens if `onboarding-ms` stops after saving the onboarding and
   before starting the orchestration?
2. **Crashes.** Does the process resume correctly after a crash between an effect and its record?
3. **Declarative plans.** Can one generic orchestrator run a pinned definition?
4. **Personal data.** Can the stored inputs and outputs be limited to identifiers?
5. **Operations.** Are cost, network access and recovery in another region acceptable in PROD?

If all five answers are acceptable, prefer the SDK: it replaces the riskiest code we would
have to write. Otherwise build the worker.

**Most of the design stays the same either way.** The pending command, recovery scan,
conditional commit, activity rules, versioned definitions and migration waves are needed with
both. Only claiming, step checkpoints and retry scheduling change.

## When to reconsider Temporal or Camunda

- Workflows need long timers, compensations or complex coordination between children.
- Other domains need the same engine, so its operating cost can be shared.
- Business users need to model processes themselves.

[c-jobs]: https://docs.camunda.io/docs/components/concepts/job-workers/
[c-incidents]: https://docs.camunda.io/docs/components/concepts/incidents/
[c-messages]: https://docs.camunda.io/docs/components/concepts/messages/
[c-versions]: https://docs.camunda.io/docs/components/best-practices/operations/versioning-process-definitions/
[c-license]: https://docs.camunda.io/docs/reference/licenses/
[c-storage]: https://docs.camunda.io/docs/self-managed/concepts/secondary-storage/
[t-timeouts]: https://docs.temporal.io/encyclopedia/detecting-activity-failures
[t-messages]: https://docs.temporal.io/encyclopedia/workflow-message-passing
[t-versions]: https://docs.temporal.io/production-deployment/worker-deployments/worker-versioning
[t-events]: https://docs.temporal.io/workflow-execution/event
[t-activity]: https://docs.temporal.io/activity-definition
[t-retry]: https://docs.temporal.io/encyclopedia/retry-policies
[t-storage]: https://docs.temporal.io/temporal-service/persistence
[ms-aca]: https://learn.microsoft.com/azure/container-apps/workflows-overview
[ms-dts]: https://learn.microsoft.com/azure/durable-task/scheduler/durable-task-scheduler
[ms-dr]: https://learn.microsoft.com/azure/durable-task/scheduler/disaster-recovery
