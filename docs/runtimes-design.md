# Runtimes Design

Runtimes (`runtimes/`) turn functions and workflows into runs: they declare the kinds of their executables, tasks and runs, build run specs and runnables, and read back status. They implement the contracts of core described in [core-design.md](core-design.md) "Runs and runnables"; frameworks execute what they build ([frameworks-design.md](frameworks-design.md)).

The rules stated here are binding for code changes in runtimes (see `AGENTS.md`).

## What a runtime declares

- **Specs**, each with `@SpecType(kind, entity)` (see [core-design.md](core-design.md) "Specs, schemas and registries"):
  - the executable (function or workflow) spec: the runtime kind, no `@SpecOf`;
  - each task spec: exactly one `@SpecOf(<executable entity>, <executable kind>)`;
  - each run spec: `@SpecOf(Task.class, <task kind>)` and `@SpecOf(<executable entity>, <executable kind>)`, the same executable as its task.
- **The runtime**: a `Runtime<S, Z, R>` (usually extending `AbstractBaseRuntime`) annotated `@RuntimeComponent(runtime = <executable kind>)`: its identity.
- **A run lifecycle manager for every run kind**, declared with `@LifecycleManagerType(type = Run.class, kinds = <run kind>)`, either on a class extending `RunLifecycleManager` or on the `@Bean` method building it in the runtime config (one line: `new RunLifecycleManager<>(runtime)`). There is no default: a run kind without a manager can not be operated.

Kinds and relations are never derived from names (kind prefixes, `<task kind>:run`): only the annotations count.

## What a runtime does

- **Build**: `build(run)` produces the run spec, merging the executable, task and run specs. The runtime trusts what it receives: semantic checks on references (the task of a run is of the right kind, a model comes from a store) belong to validators (planned: `docs/validators-plan.md`), not to runtimes. What later steps need from resolved references (ex. the name vLLM serves the model under) is resolved here and written in the run spec: commands and status callbacks read it from the spec, never resolve it again.
- **Commands**: `run`, `stop`, `resume`, `delete` produce the runnable for the framework. `delete` may return `null` when nothing is left to delete. `resume` is unsupported unless the runtime overrides it.
- **Status**: callbacks (`onRunning`, `onComplete`, …) return the runtime status `Z` contributed to the run, from the observed runnable.
- **Commands and callbacks of a run** read the run, never its executable: the function or workflow may be gone (deleted, its runs deleted after it), and a run must still stop and delete.
- **Runs started by a run** (ex. hydra subtask runs, `job_ref` to the job run) live by themselves ([core-design.md](core-design.md) "Delete and finalize"). Propagating the delete to them is an `onDeleting` effect of the runtime (`HydraSubtaskRunsEffect`) through the run service, never a callback or a repository delete: a failed request fails the delete of the parent run, nothing waits for them.

The run FSM (`BaseRunState`) offers `BUILD`, `RUN`, `STOP` and `RESUME` to callers as actions; `DELETE` and `ERROR` stay internal (see "What callers can invoke" in `docs/core-design.md`). Runtimes building their own states keep the same marks.

## Credentials and configurations

Runtimes never inject default credentials or platform configurations into runnables: the core post processors do it (`RunCredentialsPostProcessor`, `RunConfigurationPostProcessor`, see [core-design.md](core-design.md) "The step pipeline"). A runtime managing credentials itself (Hera, KFP pipelines, with restricted credentials) sets them on the runnable, and they are kept.

A runtime may publish its public options with its own `ConfigurationProvider` (see [providers.md](providers.md) "Configurations"): no secrets, nothing specific to a user. The python runtime publishes `python_versions`, the versions (`3.10`, ...) with every image configured (`images`, `base-images`, `serverless-images`).
