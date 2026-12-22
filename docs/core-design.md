# Core Design: Entities, Lifecycle, Persistence, Identity

This document explains how entities are described and stored and how their lifecycle is driven in DigitalHub Core: specs and their registries, the roles of entity services, repositories, the lifecycle manager and the FSM, how concurrent operations are ordered, and on whose behalf operations run.

The rules stated here are binding for code changes (see `AGENTS.md`): a change of behavior in these areas must be agreed and then documented here.

Scope: the core, that is `modules/` and `application/`, including the contracts runtimes and frameworks implement (`runtime-base`). Separate modules have their own design: runtimes (`runtimes/`) in [runtimes-design.md](runtimes-design.md), frameworks (`frameworks/`) in [frameworks-design.md](frameworks-design.md), triggers and their actuators (`trigger-base`, `triggers/`) in [triggers-design.md](triggers-design.md), credentials and configuration providers in [providers.md](providers.md), the audit trail in [audit-design.md](audit-design.md).

## Overview

Four layers cooperate on every entity:

| Layer | Class | Responsibility |
|---|---|---|
| Entity service | `BaseEntityServiceImpl` | API facing operations: create, update, delete, search. Validates input, takes the turn, decides between a plain write and a lifecycle transition. |
| Lifecycle manager | `BaseLifecycleManager` (on `AbstractLifecycleManager`) | Drives objects through their FSM: plans and executes steps, runs processors, post processors and effects, persists each step. |
| FSM | `Fsm`, built by kind-specific factories | Owns the state graph and the business rules of each transition. Written by the owner of each entity kind. |
| Repository | `BaseEntityRepositoryImpl` | The persistence port: atomic writes, events after commit, cached reads. |

The guiding idea: **data changes are atomic, orchestration is not**. A transition may call Kubernetes, build an image or create other objects: none of this can be rolled back. So only single writes are transactional, everything else is designed to be consistent without transactions: operations on the same object are ordered, the FSM guards every state change, and failures are recorded instead of undone.

Searches go through the entity's filter (`EntityFilter`, in commons): `EntityService.createFilter()` (and `TaskService.createFilter()`) returns an empty filter of the entity's own type, its `fields()` are its public setters, and `toSearchFilter()` builds the criteria that the service's converter maps to entity fields. Controllers bind the typed filter class from query parameters (OpenAPI, validation); other boundaries (MCP) get the filter from the service, set the fields by name with the same binding and validation, and build the search with the same logic. Nothing outside the filter lists or translates its fields.

## Specs, schemas and registries

An entity carries `metadata`, `spec` and `status` as maps. What they contain for a kind is declared by classes: `Spec` classes for the spec of each entity kind, `Metadata` classes for metadata sections (`metadata.base`, `metadata.relationships`, …), `Status` classes (`status.run`, `status.k8s.run`, `status.python`, …), extension definitions, and so on. Each class is annotated `@SpecType(kind, entity)`, optionally with a UI schema and with its parents (`@SpecOf(entity, kind)`, repeatable, declared on the child: a task kind belongs to a function kind, a run kind to a task kind and to the same executable kind).

A **registry** per type (`SpecRegistryImpl<D>`: one per entity, plus `Metadata`, `Status`, `Extension`, `ExtensionDefinition`) scans the declarations at startup, generates the JSON schema of each class and serves them:

- `SpecRegistry`: the class of a kind, to build and parse specs;
- `SchemaService`: the schema of a kind, all schemas, the schemas declaring a parent (`Schema.Of`, `?of=<ENTITY>:<kind>` on the API).

**Registries only register.** They hold what was declared, as declared, and know nothing about who produces or consumes it: which runtime builds a run, which processor writes a status field, which client reads a schema. They do not check registrations against each other, nor against other registries, and there is no startup validation of the global picture. A declaration that can not be registered (no default constructor, blank parent kind) is skipped with an error; a duplicated kind fails.

**Consumers check what they rely on, when they use it**:

- entity services build the spec through the registry and validate it formally (`SpecValidator`, bean validation) on create and update;
- the schemas API, the console and other clients read schemas and parents;
- triggers look for the run kind whose parent is the task kind, and fail when there is not exactly one;
- semantic checks (references between objects, "the model must come from a store") belong to validators invoked per entity and kind (planned: `docs/validators-plan.md`), not to the registry nor to runtimes.

A wrong declaration therefore shows up at the first use of that kind, by whoever relies on it.

The reason: a registry is shared by every consumer. Tying it to the needs of one (which runtime, which producer, which chain of parents must be complete) couples modules that must stay independent, and makes the startup depend on a global picture nothing actually needs as a whole.

**Identity is declared by annotations.** What a component is and what it serves is stated by annotations read by its registry or router: `@SpecType` and `@SpecOf` for specs, `@ProcessorType`, `@PostProcessorType`, `@EffectType`, `@ActionType` for the step pipeline, `@LifecycleManagerType(type, kinds)` for lifecycle managers (on the class or on the `@Bean` method building it), `@RuntimeComponent` for runtimes, `@ActuatorComponent` for trigger actuators. It is never derived from generics, naming conventions (kind prefixes, `<task kind>:run`) or interface methods. Generics type the code (inputs, outputs, the entity a manager works on), they do not identify it.

Status is written by core (lifecycle, runtimes, processors), never validated against a class: its schema stays open (no `additionalProperties: false`). Status classes are registered like metadata sections: each declares its own kind (`@SpecType(kind = "status.<name>", entity = Status.class)`) in the `Status` registry. Like every definition, a status class does not name who writes it (entity kinds, runtimes, processors), and specs do not name their status class.

## Persistence and transactions

Every repository write (`create`, `update`, `delete`) runs in its own transaction (`REQUIRES_NEW`), inside the object's turn, and publishes its `EntityEvent` from within that transaction, so listeners (index, relationships, notifications, audit) run after commit (`AFTER_COMMIT`). Services, lifecycle managers, finalizers, dispatchers and any other orchestration code are **not** transactional: never add `@Transactional` to them. Listeners must not rely on an outer transaction: when an event may be published outside one, they use `fallbackExecution = true`.

Why `REQUIRES_NEW` when callers are not transactional anyway: async dispatch may reuse threads, and a stray outer transaction must never make a write part of someone else's unit of work. When an outer transaction is detected the repository logs it at debug level.

Details worth knowing:

- `create` uses `persist`, after checking existence inside the turn: an existing row is never silently overwritten. Only unique constraint violations become `DuplicatedEntityException`; other integrity errors are store errors.
- `update` rebuilds the entity from the DTO and restores the fixed fields (`id`, `kind`, `project`, `name`, `created`, `createdBy`). Derived entities may freely change any other field.
- Bulk deletes are done object by object (see "Delete and finalize").

This contract (each write atomic, its event delivered once durable) keeps transaction details out of services and lifecycle code. A different repository implementation, for example one backed by Kubernetes custom resources, can implement the same interface.

Known limitation: events are kept in memory. A crash between commit and delivery loses the event (an outbox would be needed to guarantee delivery).

## Per-object turns

Operations on the **same object** are executed one at a time, in no particular order. Operations on different objects are independent. This is implemented by `EntityLockManager` (local implementation: `LocalEntityLockManager`), one shared component used by services, lifecycle managers and repositories:

- keyed by DTO type and id;
- re-entrant per thread: a service holding the turn can call the lifecycle manager and the repository for the same object without blocking itself. A whole service → lifecycle → repository chain is one operation;
- locks are released from memory when unused;
- waiting is bounded (60s by default); a timeout names the thread holding the turn;
- `runAfterRelease` defers work until the current thread fully releases the turn (outermost release).

Taking turns is only useful if the operation reads the object **inside** its turn. So every operation starts from the stored object read within the turn, never from a copy read before. When the lifecycle manager is called by a caller already holding the turn (for example the service), it trusts the DTO the caller read.

Two further rules keep turns safe:

- **Never wait for another object's turn while holding one.** Work on other objects (finalizers, triggered runs) happens after release or asynchronously. This prevents lock cycles.
- **Turns belong to a thread.** FSM logic, processors and post processors run on executor threads while the caller holds the turn: they must never write to the object being processed, they return data instead.

Reads never take a turn: they see the last committed version.

The local implementation covers a single replica. The interface allows a distributed implementation later (database row lock, Kubernetes Lease) without changing callers.

## State and the FSM

**Only the FSM changes state.** The FSM, defined per entity kind by its owner, is the authority on which transitions are valid and what they do. Everything else respects it:

- an update that does not change state keeps the stored state, and a missing state in an update means "keep the current one";
- a state change requested by an update or a create goes through the lifecycle manager.

The lifecycle manager offers two ways to move an object:

- `perform(event)`: "execute this", one step. Find the transition matching the event on the current state and follow it.
- `handle(state)`: "I observed this state, reconcile". From the current state, find the shortest path to the target (`Fsm.pathTo`: breadth first, at least one step, transitions in declaration order) and walk it step by step. Reaching the same state requires an explicit self loop in the FSM (used for progress updates such as `RUNNING → RUNNING`).

The path is planned **before** anything runs: when there is no path, `InvalidTransitionException` is thrown and nothing is written. FSM authors are responsible for graphs without ambiguous paths.

Path traversal is for internal use only (for example creation, or a lifecycle concluding a delete). External calls, from users, always go through `perform`: one step. Observed states, such as runnable callbacks, use `handle` **without traversal** (`traverse = false`): only a direct transition from the current state, one step. When there is none the observation is stale or repeated, `InvalidTransitionException` is thrown, nothing is written and the caller ignores it. The reason: a path may cross command transitions (`STOP`, `RESUME`, `DELETE`). An echo arriving on a finished run would otherwise walk it through `DELETING`, running its finalizers or deleting it, and a late `RUNNING` on a stopped resumable run would resume it.

**Events are requests, transitions without an event are callbacks.** A transition with an event is reached by `perform` (actionable when offered to callers, see "What callers can invoke"; otherwise sent by core itself, as `ERROR`, `DELETE`, trigger `FIRE`); a transition without an event is reached only by `handle`, when core observes something (ex. `RUNNING → COMPLETED` from a runnable callback). A state with at least one callback transition is **transient**: core leaves it on its own, the object is still progressing. The other states wait for a caller or are final.

Creation persists the object as `CREATED` first, so the full lifecycle (processors, effects, events) applies to every step, then walks to the requested state. For example a run created as `BUILT` goes `CREATED → BUILT`, and the build logic runs.

A transition works on a copy of the object; from its result only `metadata`, `spec` and `status` are taken back. Every other field is effectively final.

### Failures

- **Invalid transition, or no path**: thrown back to the caller. Nothing is written, the object does not move to ERROR.
- **FSM executor full**: the transition never started, so it is thrown back to the caller, nothing written.
- **Failure during a step**: the step's logic may already have acted on the outside world, and that can not be undone. The object moves to ERROR, with no automatic recovery (the FSM decides what is allowed from ERROR, at least deleting again), keeping the partially changed DTO: it records what was done. When the transition logic timed out its changes are discarded and the pre-step DTO is used. The ERROR step receives the operation input (runtimes use it to clean up) only when the ERROR transition accepts it, otherwise `null` (see below).
- If ERROR itself can not be reached, the failure is propagated.

All lifecycle writes go through `AbstractLifecycleManager.exec` (write-back under the turn) and all reads through `AbstractLifecycleManager.read`: `BaseLifecycleManager` never calls the repository directly.

### Transition inputs

An operation may carry an input: a runnable observed by a framework, the `TriggerRun` of a fired trigger, or the JSON payload of an API call. The transition logic is a lambda typed on its input, and Java erases that type: the lambda casts the input when it is called, even if it never reads it. Without a guard, a payload of the wrong type fails the step with a `ClassCastException` and moves the object to ERROR, and the ERROR step fails the same way.

So transitions **declare** the type of their input, on the transition itself (the FSM is the contract):

- `withInternalLogic(Class<I>, logic)` declares it along with the typed logic (the compiler binds the two), `.input(Class)` declares it for parameterized types (ex. trigger `FIRE` with `TriggerRun`);
- the FSM checks the input before executing: `null` is always accepted, an undeclared type accepts anything, a mismatch is an `InvalidTransitionException` and nothing is written;
- `handle` checks the input against every step of the planned path before the first one: a step rejecting it halfway would leave the previous ones done;
- the ERROR step receives the operation input only when the ERROR transition accepts it, otherwise `null`. ERROR is the only transition that receives inputs of different types by construction (the input of whatever failed), and a failure must never cause another one.

A lambda carries no generic signature, so the type can not be derived from it. Run states take it from the runtime class (`Runtime<S, Z, R>`, R resolved via `ResolvableType`), because for runs that is where R is bound: the runtime is only a convenience, the declaration is still on each transition.

## Actions: genuine and logical

Users act on objects with `POST /{id}/{action}`, optionally with a JSON body as the input. Two kinds of actions hide behind that call, and clients do not need to know which one they are using:

- **Genuine** actions change the object itself: STOP on a run, UPLOAD on an artifact. They are FSM events: one step, the result is the object.
- **Logical** actions leave the object untouched and produce something else: RUN on a function produces a run, CLONE on a run produces a new run, DEPLOY on a model finds or creates a serving function and runs it.

Modelling a logical action as an FSM self loop (ex. `READY -(RUN)-> READY` plus a caller effect creating the run) would write and publish the function on every run, queue concurrent runs on its turn, create the run on behalf of the function OWNER (the caller effect runs in the owner scope), return the function instead of the run, and lose any failure of the run creation (effects run after the turn, they can only log). A logical action has nothing to record on the object, so it lives outside the FSM.

Logical actions are beans implementing `Action<D, I, O>` and annotated with `@ActionType(actions, type, kinds, states)`, collected per type in an `ActionRegistry`, the same way effects are. They are served by the lifecycle manager itself, so every caller holding a `LifecycleManager<Function>` (or a `FunctionManager`) can `perform(function, "RUN", input)`:

- `perform` looks for a logical action first (a kind-specific one wins over one for any kind), then falls back to the FSM event;
- `perform` returns `<O extends BaseDTO> O`: the caller asks for a specific action and must know its result type, as it does for the input type. Existing callers of genuine events infer `O = D` and are unchanged. The variant with a caller effect stays FSM-only and returns `D`: managers that wrap `perform` override only that variant;
- the action reads the stored object, checks the declared `states` and the input against `I` (resolved from the class generics), then runs on behalf of the caller, who owns whatever is created. No turn, no owner scope, no step, no event on the object;
- it is refused while the current thread holds the object turn: it works on other objects, and waiting on their turns while holding one breaks the ordering rules;
- two actions with the same name and kind fail the startup; an action named after an FSM event of the same type is a programming error and fails the call.

Actions use the services and lifecycle managers of what they produce (`runManager.create`, then `perform(RUN)`), never repositories. They compose: DEPLOY can create a function and then perform RUN on it. An extension module adds an action by providing a bean, for example DEPLOY for its own model kind.

### What callers can invoke

Core can perform every FSM event; callers (`POST /{id}/{action}`) only the **actions** of the kind: the logical actions, plus the FSM events declared **actionable** by the FSM author (`Transition.Builder.actionable()`, `BaseEntityStateBuilder.actionable(events)`, opt-in). The flag does not say who may send an event: it says the event is also offered as an action, like the logical ones. Events used by core protocols (`DELETE` through the delete service, trigger `FIRE`, `ERROR` on runs and triggers) stay internal. An event is actionable on all its transitions in an FSM or on none: support is checked by name.

- `LifecycleManager.actions(dto)` lists the actions of the object's kind, all of them, each with the states it is available from (source states of the actionable transitions, declared states of logical actions, empty for any), the schema of its input (logical actions only: an event's declared input is passed by core, never by callers) and the entity of its result. It depends only on the kind, never on the current state: callers resolve availability against the state of the object. The actionable events are read once from the definition of the graph (`Fsm.Factory.getStates()`), without an object; logical actions come from the `ActionRegistry`, which generates the schema of their input when registering them.
- `LifecycleManager.states(dto)` lists the states of the object's kind (the states defined in the FSM, read from the same pass over its definition), each with its properties: `transient` (see "State and the FSM"). Same rules as the actions: it depends only on the kind, callers compare it with the state of the object. Callers see the states and the actions, never the transitions between states.
- `GET /{id}/states` serves the states (`[{"name": "RUNNING", "transient": true}, …]`), on the same controllers as `/actions`: what an object can take, next to what callers can do.
- `GET /{id}/actions` serves the list; `POST /{id}/{action}` refuses a name not in it (nothing written) and leaves the current state to `perform`: the FSM refuses invalid transitions, actions check their declared states.
- The API payload of a logical action is converted to its input type `I` before dispatch; a payload that can not be converted is refused before calling the action.

## The step pipeline

A lifecycle operation (`perform` or `handle`) runs on behalf of the owner, inside the object's turn. Each step:

```
turn acquired, stored object read
│
├─ 1. FSM transition logic        fsm executor, copy of the dto, 10s
├─ 2. processors                  metadata → spec → status batches, 10s each
├─ 3. post processors             chained on the transition output, 10s each, 30s chain
├─ 4. write                       via exec (DELETED removes the object)
└─ 5. effects                     async, fire and forget (detached transitions: see below)
│
next step (handle walks) or turn released
│
├─ caller effect, once per written step, in order (ERROR included)
└─ one LifecycleEvent for the whole operation
```

Every stage is time bounded, so a step is bounded too.

### Processors

Processors contribute partial `metadata`, `spec` or `status`, merged into the object being processed. They receive the operation **input** (for example the runnable reported by a runtime callback).

- Batches run in order: metadata, then spec, then status. Each batch sees the results merged by the previous batches.
- Within a batch processors run in parallel, each on its own copy of the object: they never see each other's changes. `@Order` decides the merge order.

### Post processors

Post processors (`PostProcessor`, registered with `@PostProcessorType`) alter the **output** of a transition, typically the runnable a runtime produced, never the object. They are chained in `@Order` (default lowest precedence): each receives a copy of the previous output and returns a new one, or null to keep it. Registering on the stage `"*"` runs a post processor on every stage. A transition produces at most one output: for runs, one runnable with the run id.

Examples: `RunCredentialsPostProcessor` and `RunConfigurationPostProcessor` (highest precedence) inject the owner's credentials and the platform configurations into runnables. Credentials are filled only when the runnable has none, so runtimes managing credentials themselves keep theirs; configurations are appended. Both fail explicitly. `S3CredentialsProcessor` and `RunInitializerProcessor` then adapt the runnable.

### Selection by kind

Processors, post processors and effects are registered by entity type and stage. They can also be limited to some kinds of the type with `kinds` on `@ProcessorType`, `@PostProcessorType` and `@EffectType` (the same attribute as `@ActionType`): exact match, omitted means every kind. For example the Hugging Face model processors declare `kinds = HuggingfaceModelSpec.KIND`. Declaring the kinds instead of checking `dto.getKind()` in the code keeps the declarations uniform, and saves the work done for every processor called (its own copy of the object, an executor task, a time bound) only to return nothing. Filters on anything else, such as the type of the runnable, extensions or relationships, cross kinds and stay in the code.

### Failure rule for processors and post processors

Implementations are responsible for signalling real failures:

- throwing `CoreRuntimeException` fails the step, and the object moves to ERROR;
- any other exception, a timeout or a full executor is logged and skipped, so a badly written processor can not break the whole system.

### Effects

Effects (`Effect`, returning `void`) are side effects: they are dispatched asynchronously after the step is written, each one isolated, and they never influence the transition. Example: the autoscaler, which requests a stop or a restart through the run lifecycle.

Effects of a detached transition are the exception: they run in order on the detached execution, never also dispatched asynchronously, and their failure matters (see "Detached transitions"). Finalizers are effects of this kind.

### Caller effect and events

A caller of `perform`/`handle` may pass its own effect. It runs after the turn is fully released, once per written step, with the persisted object. ERROR steps are included: the effect checks the state it receives. For a detached step the caller effect runs later, on the detached execution (see below).

Then **one** `LifecycleEvent` is published for the whole operation, carrying the final state. Intermediate steps of a walk are not published: how many steps were needed is not part of the caller's intent. Events are for publishing outcomes. Processing must never be driven by events: it belongs to the FSM, processors, post processors and effects.

## Detached transitions

Some transitions do work that can take long, minutes or hours: deleting the files of an artifact, waiting for Kubernetes to remove a job, deleting every child of a project. They can not hold a caller, nor a turn, nor fit the 10s bounds of a step. The FSM declares them **detached** (`Transition.Builder.detached()`); nothing else changes in the FSM, which stays self contained.

```
caller: perform(DELETE)                         detached execution (virtual thread)
│                                               │
├─ step written as usual (→ DELETING)           ├─ delay (backoff by attempts, capped)
├─ registered in the DetachedRegistry           ├─ stage effects, in @Order, no time bound
└─ returns: the object is DELETING              │    CoreRuntimeException → ERROR
                                                ├─ turn acquired, object re-read
                                                │    still DELETING? → caller effect
                                                │      (calls on the manager re-enter the turn)
                                                └─ done, or scheduled again
```

- The step is written synchronously by the caller: an invalid transition still throws back, nothing written. Only the effects and the caller effect are detached.
- The **caller effect decides** what comes next, looking at the actual object, and acts like any code: `handle(DELETED)`, `perform(DELETE)` again, or nothing. It runs inside the object's turn after re-reading it, and only if the object is still in the detached state; its calls re-enter the turn. That is the whole safeguard: nobody can move the object between the check and the act, and a late callback can never resurrect or delete an object that someone else moved to ERROR meanwhile.
- A `perform`/`handle` started from the detached execution of the **same** object writes its step now, and its detached part is scheduled again, delayed. With the same state it keeps the same registry entry: the start time is kept, attempts are counted and drive the backoff (1s base, 1h cap by default).
- Detached work of **other** objects reached from a detached execution (a project deleting its children) runs **inline** in the same thread and is never registered: the parent sees the result when the call returns.
- At most one live execution per object and state: launches collapse into it.
- The execution runs as the owner (the security context is captured explicitly when the operation is scheduled) and continues the **trace** of the operation that scheduled it, retries included: `DetachedOperations` applies a task decorator in the scheduling thread, set by the application to carry the trace only ([audit-design.md](audit-design.md)).

The registry (`detached_operations` table, JDBC) is the ledger of executions in progress:

- after the **timeout** (12h by default, `lifecycle.detached.timeout`) the execution is interrupted (cooperatively) and the object moves to ERROR;
- after a **restart**, entries left without an execution move their object to ERROR (`DetachedRecovery`). They are never re-run: effects and services may have held state in memory, so resuming autonomously is not safe. The ERROR is visible to the user, on the object and in parent/child views, and the user can operate again from ERROR. The reason goes in the status message, never as a transition input. Every recovered entry is observed on its own (`detached.recovery`), with its own trace.

Transitions without an event are a design feature: they can be reached only via `handle`, for example `DELETING → DELETED`.

FSM definitions are beans injected into their managers. To avoid dependency cycles they never inject a service or manager of their own type; other dependencies are resolved lazily (`ObjectProvider`). Heavy work belongs to effects, which the effect registry resolves lazily.

## Delete and finalize

Deleting an object usually means cleaning up what it owns: child objects (a project's functions and runs, a function's tasks) and content living elsewhere (files in stores, logs, metrics, registry images, Kubernetes resources). That is the finalizers' job.

There is no `cascade` option: every delete, on every path (API, bulk, operations, internal), cleans up what the object owns. No orphans. What the platform must not remove is protected by ownership, not by a flag: external files and resources are never owned (see "Files and ownership").

**No orphans and no invisible resources.** An object is removed only when nothing it owns is left. While children or owned content remain, the delete keeps going (`DELETING`, retried) or ends in ERROR, possibly by timeout; it never concludes `DELETED` and drops the object with children still there. Eventually ERROR by timeout is acceptable; leaving something behind without a visible owner is not. A project is never removed while any of its children exist.

Runs are derived from an executable parent (a function, a workflow) but live by themselves once created: a run is a visible object of its project, owned by the project. Runs started by another run (related by `STEP_OF`) live by themselves as well: they complete their own delete, with their own retries, a failure stays visible on them, and they are still removed with the project. Nothing in the run lifecycle waits for them: propagating delete, stop and error to them is an effect of the framework that starts them ([frameworks-design.md](frameworks-design.md)), never run lifecycle logic.

`AbstractBaseRuntime.resume` throws `UnsupportedOperationException`: runtimes supporting resume override it. The RESUME states of the run FSM stay for every runtime, and frameworks keep their resume.

`ERROR` on runs is internal (see "What callers can invoke"): core can fail a run explicitly (`perform(ERROR)`), callers cannot. Every move of a run to `ERROR` outside `DELETING` cleans up its resources (`runtime.delete`, "not found" is done), whether observed, handled or performed by core: nothing is left behind. `DELETING` is never interrupted: it is a critical path and detached, so from `DELETING` `ERROR` is reachable only via `handle` and the delete is not cleaned up again.

**Finalizers are effects on the `onDeleting` stage**, many per type, ordered with `@Order`, idempotent (retries re-run them). They use services and managers, never repositories: children have children, and going through their lifecycle keeps every level consistent. Shared logic lives in base classes extended per type (`BaseFilesFinalizer` and `BaseVersionableFilesFinalizer` for artifacts, data items, models and extensions, see "Files and ownership"; `BaseEntityMetricsFinalizer` for runs and models).

### With a lifecycle

The FSM has a detached `DELETING` state with a retry loop:

```
CREATED | READY | ERROR | ...  -(DELETE)->  DELETING   [detached]
DELETING                       -(DELETE)->  DELETING   [detached, retry]
DELETING                                ->  DELETED    (no event)
DELETING                                ->  ERROR      (no event)
```

The finalizers run as the detached effects of `DELETING`, then the caller concludes. By default the conclusion is the inline lambda passed by `BaseEntityServiceImpl.doDelete`: still `DELETING`, so `handle(DELETED)`, which removes the object. A failed removal of owned content throws `CoreRuntimeException`: the object moves to ERROR with the message and the user deletes it again; a missing item (404) is not a failure.

Entities that must wait for children conclude in their own lifecycle manager, which wraps `DELETE` for every caller (API, lifecycle actions, parent finalizers); their service overrides `doDelete` without a lambda:

- **runs**: the runnable is the child. While it is still in a runnable store the run deletes again later; once it is gone the run reaches `DELETED`.
- **functions and workflows**: their runs are the children (runs referencing them in `spec.function` / `spec.workflow`, with the id). The runs finalizer (`FunctionRunsFinalizer`, `WorkflowRunsFinalizer`, first in order) requests the delete of every run not already `DELETING`, through the run service; a failed request moves the object to ERROR. The tasks finalizer deletes the tasks only when no run is left. Then the lifecycle manager checks the runs: one in ERROR fails the object, runs left mean another pass later, none concludes the delete. No run outlives its function or workflow.
- **projects**: the project finalizer deletes every child one by one (inline, skipping children already `DELETING`), and removes the shared content (files, secrets, labels, shares) only when no child is left. Shares grant access: a failed revoke moves the project to ERROR, since leftovers would apply to a later project with the same name. Then the project lifecycle checks the children: one in ERROR fails the project, children left mean another pass later (a run waiting for Kubernetes), none concludes the delete. No orphans, shared content removed last.

Runs started by a run of a function (step runs, subtask runs) belong to their own function: they are deleted with it, and propagated by the effects of their framework or runtime.

Triggers have no `DELETING` ([triggers-design.md](triggers-design.md)).

### Without a lifecycle

The object is not fully managed. `BaseEntityFinalizer`, which every entity extends, runs the type's `onDeleting` effects first, outside the object's turn (they act on other objects), best effort: every effect runs and failures are logged. Then the object is removed. There is no state to move to ERROR. Extensions always finalize; tasks always delete their runs, then the task.

### Bulk deletes and internal work

Bulk deletes (`deleteByProject`, `deleteByKind`, …) go object by object through the single delete: the same flow, each object in its own turn, a failure logged without stopping the others.

Internal work uses the lifecycle and service APIs directly, for example a trigger firing creates its run as `BUILT` and then performs `RUN`. `EntityOperation`s are only used to dispatch work asynchronously.

### Users

A user's content is the user's: deleting the user removes all of it, and only it. There is no user object (no state, no lifecycle), so the user delete is driven by `MyUserManager` through `UserFinalizer`s (application, `core.user`), ordered with `@Order`, idempotent, keyed by the user name:

1. owned projects, deleted as a whole (their content goes with them, whoever created it);
2. objects owned by the user in projects of others, one by one through their services, skipping the ones already `DELETING`;
3. shares to the user and made by the user;
4. the user record (roles and attributes, see "Authentication and core identity");
5. tokens, always last.

Each finalizer attempts every item and throws at the end when some failed; every finalizer runs, also after a failure. The caller gets the errors and retries by deleting again. Tracking the operation is left to the audit trail. The user name stays in `createdBy`/`updatedBy` of other objects, logs and metrics.

## Runs and runnables

A run executes through a **runnable**, built by its runtime and executed by a framework. Core defines the contracts both implement, in `runtime-base`:

- `Runtime<S, Z, R>`: builds the run spec (`S`) and the runnable of each command (`R`), and contributes status from callbacks (`Z`). `AbstractBaseRuntime` is the base class: its `resume` throws `UnsupportedOperationException`, runtimes supporting resume override it; the RESUME states of the run FSM stay for every runtime.
- `RunLifecycleManager` with `RunFsmFactory(runtime)`: the run lifecycle, one manager per run kind (`@LifecycleManagerType`), routed by `KindAwareRunLifecycleManager`.
- `RunnableStore`s (the runnables of each framework), `RunnableListener` (frameworks acting on commands), `RunnableOperationRegistry` (the command log).

Each run has at most one runnable, with the run id: it is the run's child, found across all runnable stores by run id.

**References to the executable.** Tasks, runs and triggers name their function or workflow as `<kind>://<project>/<name>:<id>` (`Keys.FUNCTION_REF_PATTERN`, `WORKFLOW_REF_PATTERN`), the form the filters of runs, tasks and triggers search. A store key is refused at create (`invalid argument`, nothing written): by the spec constraint on tasks and triggers, by an explicit check on runs, whose specs embed the task spec without validating it.

**Status of managed runs.** Core drives managed runs (`local_execution` false). On update, `state` and `message` are taken from the stored status over the caller's (a caller's `message` is kept only while core has written none); the other status fields stay writable, since the code inside the run writes its results back. Local runs are driven by their caller.

The core and the frameworks talk through commands and observations, never through a shared state:

- **Commands** go from the core to the frameworks as `RunnableOperation` envelopes: an action (`RUN`, `STOP`, `RESUME`, `DELETE`) and the runnable, the wanted definition of the whole run ("I want this run like this"). The run transition returns the envelope, since the operation is part of its output; `RunLifecycleManager` unwraps it for the post processors (credentials, configurations, …) and rewraps it, so no other component knows about it. The runnable `state` is never a command: runners may still set one, nobody reads it.
- **Observations** go back as `RunnableChangedEvent`s: the observed state, plus the state previously stored.

Both transports are kept by design: the message channel, partitioned by the envelope id, and the application event, which keeps the flow testable without Spring messaging.

**The command log** (`RunnableOperationRegistry`, JDBC in the application, table `runnable_operations`) records every command before it is performed: one entry per runnable, a newer command replaces the previous one, an entry is closed only if still the same command (not replaced meanwhile), once its outcome is stored and published. Open commands are performed again after a restart: they are self contained, unlike the detached operations of core whose in-memory state is lost. The log assumes a single instance, as the lock manager. Which command replaces which, and how commands are performed, belongs to the listeners ([frameworks-design.md](frameworks-design.md)).

Deleting a run, as seen by core:

1. `DELETE` moves the run to `DELETING`; the transition logic asks the runtime for the delete runnable, dispatched to the framework. Every retry pass asks again.
2. The framework deletes the runnable and confirms when its resources are gone ([frameworks-design.md](frameworks-design.md)).
3. Meanwhile the run's finalizers remove logs and user metrics, and the run lifecycle checks the stores on every pass: runnable still there, delete again later; gone, `DELETED`.

Runnable events are observations, handled without traversal. They never drive a run delete: `DELETING` and `DELETED` runnables only acknowledge a delete the core requested, either the run delete or the cleanup of completed or failed runs (both `COMPLETED` and `ERROR` have a direct `→ DELETING`, so one step alone is not enough), and are ignored. For a run being deleted only a runnable `ERROR` is handled, moving the run to ERROR.

## Files and ownership

The project is the root of its files: everything lives under the **project base path**, `<store>/<project>/`, where the store is the one configured for the project or the default one. The base is resolved in one place, `FilesService.getProjectBasePath(project)`, through a `ProjectPathResolver`: a default bean (default store) and a project aware one in the application, `@Primary`, which reads the project configuration. Stores know only paths; the files module knows nothing about entity types.

Under the base, managed entities have a fixed layout; anything else is raw project files:

```
<store>/<project>/                                  project base (raw files allowed anywhere else)
  <type>/<name>/<id>/                               a version of an entity (type, name as in the key)
  <type>/<name>/<id>/extensions/<ext name>/         an extension, inside its parent folder
```

Every entity type name is reserved as first level folder. The layout gives each version its own folder, so ownership is structural: deleting an entity removes its folder, with no guessing about who else uses the files.

**The path is assigned when uploading.** `spec.path` is optional at create. On the transition to `UPLOADING` a processor of the entity type (in the application, which knows all types, `BaseFilesPathProcessor`) sets an empty path to the own folder, or validates a given one: within the own type folder it must be a folder of the same name (any version, to reuse files of a previous version); within another type folder it is invalid; anything else (other stores, external URLs, raw files) is accepted but never owned. The step returns the actual path: SDK and CLI write there directly with their keys, the console asks for upload links. After that `spec.path` is the source of truth, never recomputed, and changes only if the client forces a spec update (a warning: it may break things, like changing the store of a project).

**Uploading again.** Artifacts, data items and models move from `READY` back to `UPLOADING` to add or replace files. The step validates the path again (an invalid one fails the step: ERROR), upload links are issued again inside its folder, and the client concludes in `READY` with the updated files info (or `ERROR`). Content changes in place: `READY` never meant frozen, and readers of the object (runs) are not blocked meanwhile. Clients enter `UPLOADING` with the `upload` action (`POST /{id}/upload`, like the run and trigger actions) and upload when the answer is `UPLOADING`. `UPLOADING` is a state, not a lock: concurrent uploads are not prevented.

**Upload links** (`BaseFilesService.uploadFolder`) are issued only for objects in `UPLOADING`, inside the folder of their path; for objects not created yet, in the pre-create folder of their type, name and id. Every requested path must stay inside the allowed folder (`PathUtils.isWithin`). Extensions upload in their folder with the parent in any state (a validation report on a `READY` dataset), also before the extension exists through the parent endpoints. Clients holding keys write directly: the backend controls where paths point, not who writes.

**Deletes remove only owned folders.** A version owns `<base><type>/<name>/<id>/`; versions of the same name may share a folder (a new version reusing the code of the previous one), so the folder is removed only when no other version still in use references it: the last one removes it. Versions sharing a folder share its content, `READY` does not freeze it. An extension owns its folder (`ExtensionsFilesService.extensionFolder`). What a type owns is declared by its finalizer (`BaseFilesFinalizer.ownedFolder`, none by default). Files outside the layout, external or under an old base after a store change are never removed (they drifted, and that is fine). The project delete removes the whole base, raw files included, after its children and before its secrets, only when the base is well formed.

Why a fixed layout instead of mirroring user organization in storage: moving files is expensive and not atomic on object stores, and every path is referenced by runs, lineage and workloads. Organization belongs to the (virtual) catalog, storage addresses stay stable. Content addressed storage was considered and set aside: workloads read real folders.

## Identity and ownership

Every object has an owner (its creator). The rule:

- **The caller's identity is used only for authorization**, at the API boundary: may this user act on this object?
- **Every operation on an existing object runs on behalf of its owner**: API calls after authorization, asynchronous operations, runtime callbacks.

The reason is consistency and safety. Runtimes build credentials from the current security context. If an admin resumed a user's workspace with the admin's own identity, the admin's credentials would end up inside the user's workload.

How it works:

- `OwnerContextManager.asOwner` (`authorization`, package `authorization.owner`, with `DelegatedSecurityContext`; core's implementation in `application`) switches the security context to the owner, taken from the stored object, never from the caller's DTO. Scopes nest (deleting a child owned by someone else switches again) and restore the previous context when closed.
- The installed `DelegatedSecurityContext` carries the owner's authentication, used for execution and credentials, and the real user who asked (the actor): its name and, when known, its authentication (`getActorAuthentication()`), from which the audit trail reads the opaque user id and the flow. A nested switch keeps the first actor, name and authentication together. The auditor writes the actor's name into `updatedBy`: "B stopped A's workspace" stays visible. The audit trail records both, actor and owner, as opaque user ids ([audit-design.md](audit-design.md)).
- Creation runs as the creator, who becomes the owner.
- Asynchronous paths (operations, events, runtime callbacks) restore the owner. Runnables are always stamped with the run's owner, so all later callbacks act as the owner.
- Work handed to executor threads receives the current security context explicitly.

## Authentication and core identity

How a user authenticates TO core is kept apart from the identity core works with, and from how credentials are gathered for that identity. Methods, tokens, endpoints and configuration are described in [auth.md](auth.md). Upstream credentials (an IdP token, a personal access token, a password) are seen only at the boundary; past it there is only the core identity, rebuilt the same way on every path. This is what makes asynchronous and detached work act with the owner's full identity instead of a bare user name.

The three layers:

1. **Authentication to core (the boundary)**: `UserAuthenticationManager` verifies the credential, then resolves the identity. A **login** is any authentication with a long-lived credential: OIDC login, token exchange of an upstream token, the `password` grant, the `refresh_token` grant, a personal access token or basic credentials on the API (on every request). At an OIDC (or upstream JWT) login, the upstream claims are copied as they are under the `oidc` namespace of the user attributes. A core access token is not a login: it only builds the identity.
2. **Core identity**: `UserAuthentication`, never wrapping the upstream credential, and nothing past the boundary inspects token types. One builder for every path (API, tokens, owner context for async work, client credentials), `UserAuthenticationManager.login` / `build`, composes it from the user record; a `UserAuthentication` is never built by hand, nor a synthetic token from a user name:
   - roles: the roles assigned to the user plus the roles mapped from the upstream claims (`oidc` attributes, explicit mapping: `ROLE_ADMIN` and scoped roles as they are, anything else a project `USER` role);
   - authorities: `ROLE_USER`, the roles, project authorities always recomputed (ownership, shares, public shares);
   - attributes, nested by namespace;
   - credentials, from the providers' `process`;
   - scopes, as `SCOPE_*` authorities: only those of the credential verified at the boundary (a core access token: its `scope` claim; a personal access token, an opaque token issued by core (never recognized by the token type alone): its stored scopes, never `tokens`; anything else: none), kept when their base is supported (`api:read`, `project:foo`), plus the defaults of a credential: `api` when it has no api scope, `mcp` when it has no mcp scope (for now: opt-in later). A role named `SCOPE_*` is dropped. Identities built for async work, owner context and triggers carry no scopes and are never restricted.
   - project restriction: with `project:<name>` scopes, project authorities and scoped roles (`<project>:<role>`) are kept only for those projects; without them (or with `project`), all of them. `ROLE_ADMIN` is never removed: it stays a superuser.

   Upstream claims and scopes are taken only inside `authenticate`, from the credential it verified: the public `login` / `build` take only the user name, so no caller can supply upstream attributes (and the roles mapped from them) or scopes.
3. **Credentials gathering**: `CredentialsProvider` works only on the core identity: `process` on every identity build, `get` read only ([providers.md](providers.md)).

The user record is minimal: one `users` row per user (`UserRepository`), created at the first login, with

- `roles`: a string array in the model, a comma separated string in the table (role names can not contain commas; no database arrays, no JSON). Written only by admins or similar (the startup configuration assigns admin roles to the basic user and to the client); a login never writes it. There is no deny list: a role coming from the IdP is removed in the IdP.
- `attributes`: one JSON map nested by namespace (`{"oidc": {...}, "<provider>": {...}}`), values as plain JSON types. An OIDC login replaces the `oidc` namespace; writes merge per namespace and key under a row lock, so concurrent writers never lose each other's keys. No secrets: credentials are produced by `get` when needed.

Tokens issued by core carry only the user and the scopes: personal access tokens and refresh tokens store user and scopes, and the identity is rebuilt from the user record when they are used. A user who never logged in has a base identity (`ROLE_USER` and project authorities): after an upgrade users log in once to restore their attributes. Deleting a user removes the record (`UserRecordFinalizer`, right before tokens).

Scopes say what a token may be used for on top of the identity: they never add roles, and a token without scopes gets nothing beyond the default access. Rules:

- **What a token may do is decided by the grant issuing it**, never read from the identity: each grant maps the request to a logical one (credentials, refresh, exchange, token management) and the issuance (`TokenService.generateAccessToken`) derives the scopes from it, writes the `scope` claim and stores them in the refresh token. Callers never pass scopes, except the restrictions carried by token exchange of a personal access token (its `api:*`, `project:*`, `mcp:*` scopes: the token service applies only those). Tokens issued outside a grant (userinfo, the tokens credentials providers mint for runs) carry no scopes, whatever the caller's token had. `SCOPE_*` never appears in the `authorities` claim.
- **A token is never wider than the token it comes from**: token exchange of a personal access token is capped at its stored scopes, a refresh at the scopes stored with the refresh token. `tokens` (the token management API) is granted only by interactive logins (`authorization_code`, `password`) and kept by their refreshes; so is `mcp` (the MCP server), which token exchange also grants when requested and, for a personal access token, stored in it.
- **Scopes restrict, hierarchically**: a base scope covers its derived ones (`api` covers `api:read`, `api:write`), `<base>:write` covers `<base>:read`. `api` and `project` are restrictions: without them a token keeps its access, only their derived scopes limit it. `mcp` behaves as one for now (a default when missing), until it becomes opt-in.
- **Scopes are checked only at request boundaries**: filter chains and controllers, with `hasScope` in `@PreAuthorize` rules (never `hasAuthority('SCOPE_*')`), and the project restriction applied to the identity at the boundary. Never in services, managers or anything reached on behalf of an owner: those identities carry no scopes, so a check there would fail work done for the owner.

Upstream tokens are never passed through to other services: a provider needing a token uses one issued by core.

The MCP server (`modules/mcp`, `/mcp`) is a boundary like `/api/**`: its own filter chain authenticates through the same providers and `UserAuthenticationManager` (core access tokens and personal access tokens, no basic) and requires a scope whose base is `mcp`. Tools run on the request thread (stateless transport, `immediateExecution`), so they see the caller's identity, and owner context, turns and every rule of this document apply as on any other path. Tools call services and lifecycle managers, never repositories, never HTTP loopback.

Authorization rules on endpoints (`@PreAuthorize`) belong to the module serving them: its developer puts the rule on the final, concrete class (or on its methods). Base classes never carry a rule of their own: they carry `@PreAuthorize(Keys.CONCRETE_CLASS_RULE)`, which means "the rule of the concrete class". The convention is on the code writers, there is no check at startup:

- base (parent) classes, at any depth, carry only `Keys.CONCRETE_CLASS_RULE` at class level; a method rule on a base method is allowed and wins as usual;
- only the final class carries a real class-level rule.

Spring resolves and evaluates `@PreAuthorize` as usual: the rule on the method (or on the methods it overrides) first, then the closest class-level rule from the class declaring the method. For a method inherited from a base class that is the delegation, which evaluates the closest class-level rule starting from the class of the bean serving the call, in the same context (arguments, beans, authentication), through the variable set by core's expression handler (`ConcreteClassRuleExpressionHandler`). Inherited methods therefore get the rule of the final class; a final class without a rule gets a denial. A concrete class extending another concrete class with a real rule breaks the convention: methods declared in the parent keep the parent's rule.

Rules are written `hasScope(...) and (role or ROLE_ADMIN)`: the scope part is never bypassed by admins. The root of the expressions is core's (`CoreMethodSecurityExpressionRoot`, installed by the same handler): Spring's functions plus `hasScope('<base>')`, which requires `<base>:read` when the method serving the call (the most specific of the concrete class) is mapped only to safe HTTP methods (GET, HEAD, OPTIONS), `<base>:write` otherwise, accepting any scope covering it (`ScopeUtils`). Read or write comes from the mapping Spring already has: no annotation to add, base classes unchanged.

## Caching

Repositories cache **detached entities** programmatically (no `@Cacheable`), and build a new DTO on every read. Callers can modify the DTOs they get without affecting anybody else, and a cache hit costs a conversion instead of a database round trip.

- Single object reads load through the cache atomically: a load runs once per key, concurrent readers wait for it.
- After a write commits, still inside the turn, the saved entity is put into the cache. A write waits for an in-flight load of the same key and then overwrites it, so a slow reader can never put an old version back.
- Deletes and any failed write evict; bulk changes clear the cache. When in doubt, invalidate.
- Entries expire automatically, so old objects are not kept warm.

The cache is local to each replica: with several replicas another node may serve an older version until expiry.

## Looking ahead

The design keeps transaction and locking details behind interfaces on purpose:

- the repository contract (atomic write, event after it is durable) can be implemented on top of Kubernetes custom resources, for a core-side operator managing runnables;
- `EntityLockManager` can get a distributed implementation for multiple replicas;
- the detached registry would then need an owner or lease per entry; an operator would take over with requeues;
- an entry transition "from nothing" in the FSM (instead of the conventional `CREATED`) is planned and would make creation fully FSM driven;
- a virtual file system (folders as entities, `folderId` on the name) will organize entities without moving files: views resolve names to the latest `READY` version folder through `spec.path`;
- per-project credentials become possible since every managed access is inside the project base.
