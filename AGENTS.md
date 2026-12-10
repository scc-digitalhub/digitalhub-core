# Repository agent instructions

## Tests

- DO NOT add new tests when patching existing behavior. Only update relevant tests if they already exist.
- For NEW implementations, ALWAYS ask the user whether they want tests added before creating any tests. Do not add tests without explicit approval.

## Scope and approval

- Keep autonomous work as narrowly scoped as possible. If a change involves MORE than one module, ASK for confirmation before making the change.
- If a change modifies an external, public-facing API mapped under `/api/v1/**`, WARN the user about the API impact and ASK for confirmation before making the change.

## Core design rules (entities, lifecycle, persistence, identity)

These rules are binding. Rationale and flows: `docs/core-design.md`. Any behavior change not explicitly agreed with the user must be surfaced, never decided silently.

### Persistence and transactions

- Only repository writes are transactional: one `REQUIRES_NEW` transaction per `create`/`update`/`delete` in `BaseEntityRepositoryImpl`. NEVER add `@Transactional` to entity services, lifecycle managers, finalizers, dispatchers or any orchestration code.
- Orchestration is never atomic: external actions can not be rolled back, only single data changes are.
- Repository `update` rebuilds the entity from the DTO and then RESTORES the fixed fields (`id`, `kind`, `project`, `name`, `created`, `createdBy`): derived entities may change any other field. Keep this logic.
- Repository `create` uses `persist` (never `merge`): an existing row must never be silently overwritten. Only unique violations map to `DuplicatedEntityException`.
- `EntityEvent`s are published inside the repository transaction and delivered `AFTER_COMMIT`. Listeners must not rely on an outer transaction; use `fallbackExecution = true` when an event may be published outside a transaction.
- Bulk deletes in services go ONE BY ONE through the single delete (`delete(id)`): same flow as a single delete, no orphans.

### Per-object turns (ordering)

- Every operation on an existing object runs inside the object's turn (`EntityLockManager`, shared bean, keyed by DTO type + id, re-entrant per thread). Services take the turn for read → compute → write; lifecycle and repository writes re-enter it.
- Reads never take the turn.
- Inside a turn always start from the STORED object, read within the turn. A lifecycle call made by a caller already holding the turn trusts the caller's DTO.
- Never wait for another object's turn while holding one: cross-object work runs after release (`EntityLockManager.runAfterRelease`) or asynchronously.
- Turns are thread-bound: work running on other threads while a turn is held (FSM logic, processors, post processors) must NEVER write the same object; it returns data instead.

### State and FSM

- Only the FSM changes state. Updates without a state change keep the STORED state; a missing state in an update means "keep the current one".
- `perform(event)` executes exactly one step. `handle(state)` reconciles to a state following the shortest path (`Fsm.pathTo`: at least one step, transitions in declaration order, same state only via explicit self loop). The path is planned BEFORE starting: no path → `InvalidTransitionException`, nothing written.
- Path traversal is for INTERNAL use only. External (user) calls go through `perform` (1 step). Observed states (ex. runnable callbacks) use `handle(dto, state, input, traverse = false)`: one DIRECT step, never a path (paths may cross commands such as STOP, RESUME, DELETE); no direct transition → `InvalidTransitionException`, nothing written, the observation is ignored.
- Create persists `CREATED`, then walks to the requested state via `handle`. FSM authors are responsible for graphs without ambiguous paths.
- Invalid transitions and rejected FSM executions throw back to the caller: nothing written, no ERROR. Failures DURING a step move the object to ERROR (no automatic recovery: what is allowed from ERROR is decided by the FSM, at least deleting again), keeping the partially changed DTO (the pre-step DTO on FSM timeout). The ERROR step receives the operation input ONLY when its transition accepts it, otherwise `null`: a failure never causes another one.
- Transitions DECLARE their input type when the logic is typed on it (`withInternalLogic(Class<I>, logic)` or `.input(Class)`): typed lambdas cast the input on entry (erasure), even when unused. The FSM checks the input BEFORE executing (`null` always accepted, undeclared accepts anything): a mismatch → `InvalidTransitionException`, nothing written. `handle` checks the whole planned path before the first step. The declaration lives on the transition (the FSM is the contract); run states take R as bound by the runtime class only because that is where it is bound.
- From the FSM context take back ONLY `metadata`, `spec` and `status`: every other field is effectively final.
- All lifecycle writes go through `AbstractLifecycleManager.exec`, all lifecycle reads through `AbstractLifecycleManager.read`. `BaseLifecycleManager` must never call `entityRepository` directly.

### Actions (genuine and logical)

- `perform(dto, action[, input])` serves two kinds of actions, the caller does not see the difference. GENUINE actions are FSM events: one step on the object, the result is the object. LOGICAL actions (`Action<D, I, O>`, `@ActionType(actions, type, kinds, states)`, `ActionRegistry`) do NOT modify the object and produce something else (ex. RUN on a function → a run, CLONE on a run → a new run, DEPLOY on a model → function + run).
- `perform` (2 and 3 args) returns `<O extends BaseDTO> O`: the caller asks for a specific action and must know its result type. The variant with a caller effect is FSM only (genuine) and returns `D`; overrides in managers wrap ONLY that variant.
- A logical action: resolved by name and kind (kind specific wins over any kind, duplicates fail the startup); reads the STORED object (no turn, no owner scope, no step, no write, no event on it); checks the declared `states` and the input against `I` (resolved from the class generics) → `InvalidTransitionException`; runs on behalf of the CALLER (the owner of what is created); is refused within the object turn (it works on other objects); an action name colliding with an FSM event of the type is a programming error (`IllegalStateException`).
- Actions use services and lifecycle managers of the produced types (ex. `runManager.create` + `perform(RUN)`), never repositories, never `EntityOperation`s. Extensions add actions with beans (ex. DEPLOY for a model kind).
- API: `POST /{id}/{action}` with an optional JSON body (the input, an empty body is no input), the response is the action result.

### Step pipeline

1. FSM transition logic: on the FSM executor, on a copy of the DTO, bounded (10s).
2. Processors: batches metadata → spec → status. Each processor gets its own copy of the DTO and the operation INPUT; processors in a batch run in parallel (10s each); each batch sees the results merged by the previous ones.
3. Post processors (`PostProcessor`, `@PostProcessorType`, `"*"` = all stages): alter the transition OUTPUT, never the DTO. Chained in `@Order` (default lowest precedence), each on its own copy of the output, 10s each, 30s per chain. A transition produces at most one output (ex. one runnable per run).
4. Write via `exec` (`DELETED` → `exec(DELETE)` removes the object).
5. Effects (`Effect`, `void`): side effects only, dispatched asynchronously after the write, each isolated, never affecting the transition. For DETACHED transitions this step is replaced (see "Detached transitions").

Processors, post processors and effects (finalizers included) are selected by type and stage, and optionally by KIND (`kinds` on `@ProcessorType`, `@PostProcessorType`, `@EffectType`, `@ActionType`: exact match, omitted = every kind). Declare the kinds instead of checking `dto.getKind()` in code; filters on other things (runnable type, extensions, relationships) stay in code.

Failure handling for processors and post processors: `CoreRuntimeException` FAILS the step (ERROR); any other exception, timeout or executor rejection is logged and skipped.

After the outermost turn is released: the caller effect runs once per written (attached) step (ERROR included), in order, then ONE `LifecycleEvent` is published for the whole operation. Events publish outcomes: never perform work driven by `LifecycleEvent`s.

- Credentials and configurations are injected by `RunCredentialsPostProcessor` / `RunConfigurationPostProcessor` (all stages, highest precedence, explicit failure). Credentials are filled only when the runnable has none (runtimes managing credentials themselves, ex. Hera/KFP, keep theirs); configurations are appended. Runtimes must NOT inject default credentials or configurations.
- Internal work uses lifecycle/service APIs (ex. `runManager.create(...)` + `runManager.perform(...)`), never `EntityOperation` workarounds: operations are for asynchronous dispatch only.

### Detached transitions

- A transition declared `.detached()` by the FSM is written as any step (synchronously, by the caller: invalid transitions still throw back). Then, after the turn is released, its stage effects run on a DETACHED execution: registered in the `DetachedRegistry` (JDBC, `detached_operations`), delayed with a backoff growing with attempts (capped), on virtual threads, without time bounds, in `@Order`. `CoreRuntimeException` → ERROR, anything else logged and skipped. Detached effects are never dispatched async as well.
- After the effects, the CALLER EFFECT (the callback passed to `perform`/`handle`) runs WITHIN the object turn, only if the object is still in the detached state. Its calls on the manager re-enter the turn: that is the only safeguard, no other guard. The FSM never carries callbacks and never references the manager.
- A `perform`/`handle` started from the detached execution of the SAME object writes its step now and its detached part is SCHEDULED again (same registry entry when same state: start time kept, attempts counted). Detached work of OTHER objects reached from a detached execution runs INLINE in the same thread, never registered.
- At most one live execution per object state: further launches collapse into it.
- Timeout (12h default, `lifecycle.detached.*`): the execution is interrupted, the object moves to ERROR. Restart: entries left without execution move their object to ERROR (`DetachedRecovery`), NEVER re-run (in-memory state is lost); the user operates again from ERROR. Messages go in the status, never as transition input.
- Transitions without an event are reachable only via `handle` (by design).
- FSM definitions are beans injected into managers: never inject a service or manager of the same type into an FSM definition; other dependencies via `ObjectProvider`, resolved at call time. Heavy work belongs to effects (resolved lazily by the effect registry).

### Delete and finalize

- There is no `cascade`: every delete cleans up what the object owns (no orphans), on every path (API, bulk, operations, internal).
- Finalizers ARE effects on stage `onDeleting` (`@EffectType(stages = "onDeleting", type = X.class)`), many per type, `@Order`, `void`, idempotent (re-run by retries). They clean children and owned content (files, logs, metrics, registry images), never the object itself; they use services/managers, not repositories. Shared logic lives in base classes (`BaseFilesFinalizer`, `BaseVersionableFilesFinalizer`, `BaseEntityMetricsFinalizer`) extended per type.
- With a lifecycle: `DELETE` → `DELETING` (detached, with a `DELETING -(DELETE)-> DELETING` loop for retries) → finalizers → the caller concludes: `DELETED` (repository delete) or ERROR; `DELETING → DELETED/ERROR` have no event.
  - Default conclusion: inline lambda in `BaseEntityServiceImpl.doDelete` (`DELETING` → `handle(DELETED)`).
  - Entities with children to wait for conclude in their lifecycle manager (wrapping `DELETE` for every caller), with the service overriding `doDelete` without lambda: runs (`RunLifecycleManager`: runnable still present → delete again, gone → `DELETED`) and projects (`ProjectLifecycleManager`: child in ERROR → ERROR, children left → delete again, none → `DELETED`).
  - Children are deleted one by one by the parent finalizer (inline, skipping children already `DELETING`); shared content (ex. project secrets, labels, shares) only once no child is left. Project shares are revoked with failure → ERROR: leftovers would grant access to a later project with the same name.
  - Failed removal of owned content throws `CoreRuntimeException` (→ ERROR, delete again to retry); a missing item (404) is not a failure.
- Without a lifecycle (not fully managed): `BaseEntityFinalizer` (every entity extends it) runs the type's `onDeleting` effects FIRST, outside the turn (they act on other objects), best effort (all run, failures logged), then the repository delete. Extensions always finalize; tasks always delete their runs, then the task.
- User delete: `UserFinalizer`s (application `core.user`, `@Order`, idempotent, by user name) driven by `MyUserManager`: owned projects (as a whole), owned objects in projects of others (one by one via services, skipping `DELETING`), shares to and by the user, the user record, tokens LAST. Each finalizer attempts every item and throws at the end; every finalizer runs, also after a failure; the caller gets the errors and retries by deleting again. No user object, no state.
- Triggers have no `DELETING`: `actuator.stop()` in the `→ DELETED` logic is quick and idempotent.

### Runs and runnables

- A run has at most one runnable, with the run id: it is the run's child, found across all `RunnableStore`s by run id.
- Commands travel as `RunnableOperation` envelopes (`action` RUN/STOP/RESUME/DELETE + the wanted runnable), the mirror of `RunnableChangedEvent`. The run transition returns the envelope (the operation IS part of the output); `RunLifecycleManager` unwraps it for the post processors and rewraps it. The runnable `state` is NEVER a command: listeners act on the action, frameworks only write observed states. Both transports are kept by design (channel + application event); the envelope `id` is the partition key.
- `ERROR` is a run command too (`perform(ERROR)`, also via API). Every move to `ERROR` outside `DELETING` cleans up (`runtime.delete`, 404 = done). `DELETING` is never interrupted (critical path, detached): from it `ERROR` is reachable only via `handle`.
- Runs started by a run (Hera/KFP step runs, `STEP_OF`) live by themselves: `WorkflowStepRunsEffect` propagates delete (request, a failed request fails the delete), stop and error (stop running, fail not started, best effort). Never lifecycle logic, never waited for.
- The runnable delete is requested by the `DELETING` transition logic (`runtime.delete`), on every pass (retry). Framework deletes treat "not found" (404) as already deleted, fail on any other error of the MAIN resource (secondary resources only logged), and return the runnable in `DELETING`.
- Listener and monitors share a per-runnable turn (`EntityLockManager`, keyed by runnable type + id). The listener NEVER writes in flight: it stores the outcome after acting (removed when final); monitors re-read each runnable within its turn and confirm `DELETED` only when the main resources are gone (HTTP 404, `K8sFrameworkException.isNotFound()`).
- Listeners are actors: RUN uses the transported definition (a live stored runnable means already done), STOP/RESUME/DELETE act on the stored runnable (the transported one as fallback); `previousState` of the published event is the state stored before acting. Commands are recorded in a durable log (`RunnableOperationRegistry`, JDBC `runnable_operations`): one pending command per runnable, the latest replaces it, DELETE is terminal (only another DELETE replaces it). Retry by HTTP status: 5xx and 429 retried with backoff until a timeout (`kubernetes.commands.*`), any other failure fails now (ERROR); exhausted → ERROR outcome. Open commands are performed again after a restart (single instance). A turn not available in time → ERROR, never skip. Making a repeated call a no-op is the framework's job.
- `AbstractBaseRuntime.resume` throws `UnsupportedOperationException`: runtimes supporting resume override it (the RESUME run states stay, frameworks keep their resume).
- Runnable events are observations: `handle` without traversal (one direct step). They never drive a run delete: `DELETING`/`DELETED` runnables only acknowledge a delete requested by the core (the run delete, or the cleanup of completed/failed runs) and are ignored. For a run in `DELETING` only a runnable `ERROR` is handled (→ run ERROR).
- Monitors never wait for the runnable turn (`EntityLockManager.tryAcquire`): busy → skip, the next pass checks again. A runnable with a pending command is skipped as well: the listener publishes the outcome. A stored runnable that can not be read is observed as ERROR and its row removed (an active run moves to ERROR and its cleanup deletes the resources). Watchers (informers on pods, jobs, deployments with our labels) only signal the monitor of the runnable, coalesced per runnable; a busy runnable is retried. Listeners reconcile: they wait or fail, never skip.

### Files and ownership

- The project is the root: all its files live under the PROJECT BASE PATH, resolved ONLY via `FilesService.getProjectBasePath(project)` (`ProjectPathResolver`: default bean = default store + `/<project>/`, `ProjectAwarePathResolver` in application is `@Primary` and uses the project config store). Stores are physical (paths only); the files module has NO knowledge of entity types.
- Managed layout under the base: `<base><type>/<name>/<id>/` (type and name as encoded in the entity KEY); extensions: `<base><parent type>/<parent name>/<parent id>/extensions/<ext name>/` (`ExtensionsFilesService.extensionFolder`). Every entity type name is a reserved first level folder; anything else under the base is raw project files.
- `spec.path` is optional at create and is the SOURCE OF TRUTH: never recomputed from the layout, immutable unless the client forces the spec update (allowed, may break things: a user warning, like changing a project store).
- On the transition to `UPLOADING` the files path processors (application, one per type, `BaseFilesPathProcessor`) set an empty path to the own folder and validate: within `<base><own type>/` it must be `<base><own type>/<name>/<some id>/`; within another type folder → ERROR; anything else (external, other stores, raw) is accepted and never owned.
- `READY` → `UPLOADING` is allowed (artifacts, data items, models) to add or replace files: the path processor validates again (invalid → ERROR), then the client concludes in `READY` or `ERROR`. Clients enter `UPLOADING` with the `upload` action (`POST /{id}/upload`, `BaseLifecycleEntityController`); `UPLOADING` is a state, not a lock: concurrent uploads are not prevented.
- Upload links (`BaseFilesService.uploadFolder`): existing objects only in `UPLOADING`, inside the folder of `spec.path`; missing objects use the pre-create folder (`<base><type>/<name>/<id>/`); every requested path must stay inside the allowed folder (`PathUtils.isWithin`). Extensions upload in their folder with the parent in any state; by id only when they exist, otherwise via the parent endpoints (`/{id}/extensions/{name}/files/...`). Direct writes by key holding clients are not controlled.
- Deletes remove only OWNED folders (`BaseFilesFinalizer.ownedFolder`, default none): versioned entities own `<base><type>/<name>/<id>/`, removed when no other version of the same name in use references it (`BaseVersionableFilesFinalizer`); extensions own their folder. Files info is always cleared. The project delete removes the whole base (guarded) after its children, before secrets. Files outside the layout, external or under an old base are never removed.
- Versions sharing a folder share its content: `READY` does not freeze a shared folder.

### Identity and ownership

- The caller identity is used ONLY for authorization at the boundary.
- EVERY operation on an existing object (API, async operation, runtime callback) runs on behalf of its OWNER: `OwnerContextManager.asOwner`, with the owner taken from the STORED object, never from the caller DTO. Scopes nest and restore.
- `DelegatedSecurityContext` carries the owner authentication plus the real user (actor); the auditor writes the actor into `updatedBy`.
- Creation runs as the creator, who becomes the owner.
- Async paths restore the owner; dispatched runnables are always stamped with `run.getUser()`.
- Work submitted to other threads must receive the current security context explicitly.

### Authentication and core identity

- Authentication TO core is separate from the core identity and from credentials gathering. Upstream credentials (IdP tokens, PATs, passwords) are seen ONLY at the boundary (`UserAuthenticationManager`, grants, endpoints); `UserAuthentication` never wraps them and nothing past the boundary inspects token types.
- ONE identity builder for every path (API, tokens, owner context, async, client credentials): `UserAuthenticationManager.login` / `build`. Never build a `UserAuthentication` by hand nor a synthetic token from a user name.
- Login = any authentication with a long-lived credential (OIDC login, upstream token exchange, `password` and `refresh_token` grants, PAT and basic on the API on every request): upstream claims copied AS IS under the `oidc` namespace, attribute changes stored, user record created at the first login. A core access token or the owner context only BUILD the identity: nothing stored.
- Identity = roles assigned to the user + roles mapped from `oidc` claims (explicit mapping), `ROLE_USER`, project authorities ALWAYS recomputed, attributes, credentials from `process`.
- User record (`users`, `UserRepository`): one row per user, minimal. `roles` is a string array in the model and a comma separated string in the table (no db arrays, no JSON); written ONLY by admins or startup configuration, never by a login; no deny lists. `attributes` is one JSON map nested by namespace, merged per key under a row lock; plain JSON values, NO secrets.
- `CredentialsProvider` has two phases: `process(UserAuthentication)` runs on every identity build, derives credentials from attributes, may change ONLY its own namespace, must be cheap and local (no remote calls); changes are stored only at login. `get(UserAuthentication)` is read only: changes there are unsupported and never stored.
- Tokens issued by core store only user and scopes: the identity is rebuilt from the user record. Upstream tokens are never passed through to other services.
- The user record is removed by `UserRecordFinalizer`, right before tokens.

### Caching

- Repositories cache DETACHED ENTITIES programmatically (no `@Cacheable`); DTOs are rebuilt on every read, so callers never share instances.
- Cache updates happen after commit, inside the turn: put on write, evict on delete or any failure, clear on bulk changes. Prefer an extra invalidation over stale content.
