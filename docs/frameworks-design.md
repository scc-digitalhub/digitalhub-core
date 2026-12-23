# Frameworks Design: Listeners, Monitors, Watchers

Frameworks (`frameworks/`: Kubernetes jobs, deployments, services, custom resources, Argo, Ray, Kaniko) execute the runnables built by runtimes. They implement the contracts of core described in [core-design.md](core-design.md) "Runs and runnables": commands arrive as `RunnableOperation` envelopes, observations go back as `RunnableChangedEvent`s, commands are recorded in the command log (`RunnableOperationRegistry`).

The rules stated here are binding for code changes in frameworks (see `AGENTS.md`).

## Listeners are actors

A listener receives commands and performs them within the runnable's turn (`EntityLockManager`, keyed by runnable type and id). A command is recorded in the command log, performed, and closed when its outcome is stored and published:

- `RUN` uses the transported definition; a live runnable already stored means the command was performed. `STOP`, `RESUME` and `DELETE` act on the stored runnable, with the transported one as fallback.
- Nothing is written in flight: the runnable store only receives outcomes, after acting. An interrupted action leaves the store as it was, and the open command in the log is performed again. The `previousState` of the published event is the state stored before acting.
- One pending command per runnable: a newer one replaces it, since commands are whole intentions and the run FSM already orders them. `DELETE` is terminal: only another `DELETE` replaces it.
- Failures are retried by HTTP status: server errors and throttling (5xx, 429) may succeed later and are retried with backoff until a timeout (`kubernetes.commands.*`); any other failure gives the same answer again, so the command fails now and the runnable moves to ERROR. Exhausted retries publish an ERROR outcome: for a cleanup of a finished run the core ignores it today, leaving room for a future resolution.
- Making a repeated call a no-op (ex. `RUN` finding its resources) is the framework's job.
- A turn not available in time fails the command: actors wait or fail, never skip.

## Deleting a runnable

1. The listener, holding the runnable's turn, asks the framework to delete it and stores the outcome, `DELETING`. "Not found" (404) means already deleted; server errors are retried, any other failure on the main resource fails the delete (the run moves to ERROR); secondary resources are only logged.
2. The monitor re-reads each runnable within its turn; for a `DELETING` runnable it checks whether the main resources still exist, and only when they are gone (HTTP 404, `K8sFrameworkException.isNotFound()`) marks it `DELETED` and removes it from the store.

The main resources are resolved **by name** (`ref`), never built: the job, deployment and service names derive from runtime, task and id (additional services from project and suffix), the CR name from the runnable. A runnable that can not be built, for example with an unknown template, therefore has nothing to delete and its delete concludes, instead of waiting for a check that can never be evaluated; and the resources of a runnable whose template was removed later are still found and removed. The same holds for `STOP`, `RESUME` and the monitor refresh of a live runnable: building (`build`) is for `RUN` only, which creates the resources.

The run lifecycle sees the runnable leave the store and concludes the run delete.

## Monitors and watchers

The listener and the monitors share the per-runnable turn, so the monitor never overwrites what the listener is doing with a stale view.

Monitors are observers: they never wait for the runnable turn (`EntityLockManager.tryAcquire`). A busy runnable is being acted upon, so the monitor skips it and the next pass checks again. The same holds for a runnable with a pending command, possibly waiting for a retry: a half done delete would otherwise look like missing resources, and the listener publishes the outcome anyway.

A stored runnable that can not be read (ex. after an incompatible change) is an observation too: the monitor publishes it as ERROR and removes the row, so an active run moves to ERROR and its cleanup deletes the resources, instead of the row failing silently on every pass.

Watchers avoid waiting for the poll cycle: one informer per resource kind (pods, jobs, deployments) with our labels, shared by every framework, turns any change into a signal for the runnable named by the run label. Signals are coalesced per runnable (refresh at the end of a burst, within a max delay), the refresh is the full monitor refresh, and a busy runnable is retried. A relist (after a failed list or watch, or an expired resource version) delivers every object again as an update with the same resource version: those are not changes and never refresh. A failed list or watch is retried by the client library after one second, so the watcher backs the retries off (1s doubling, capped by `kubernetes.watchers.retry-max-delay`) and resets on the first real event of the kind.

Listeners are actors: they reconcile commands, so they wait for the turn or fail, never skip.

## Runs started by runs

Where a run starts other runs (the steps of a Hera or KFP pipeline, executed by Argo, related by `STEP_OF`), they live by themselves (see [core-design.md](core-design.md) "Delete and finalize"). `WorkflowStepRunsEffect` propagates:

- delete: it requests the delete of the step runs; a failed request fails the delete of the workflow run;
- stop and error: it stops the running step runs and fails the ones not started yet, best effort.

It is an effect, never lifecycle logic, and nothing waits for the step runs.
