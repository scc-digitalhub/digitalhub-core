# Repository agent instructions

## Tests

- DO NOT add new tests when patching existing behavior. Only update relevant tests if they already exist.
- For NEW implementations, ALWAYS ask the user whether they want tests added before creating any tests. Do not add tests without explicit approval.

## Scope and approval

- Keep autonomous work as narrowly scoped as possible. If a change involves MORE than one module, ASK for confirmation before making the change.
- If a change modifies an external, public-facing API mapped under `/api/v1/**`, WARN the user about the API impact and ASK for confirmation before making the change.

## Design (binding)

The design is documented in `docs/`: core (`modules/`, `application/`) in `docs/core-design.md`, runtimes, frameworks, triggers and providers in their own documents. The rules there are BINDING: read the section of the area you are about to change BEFORE changing code in it, and follow it. Any behavior change not explicitly agreed with the user must be surfaced, never decided silently; once agreed, update the document in the same change.

| Area | Read |
|---|---|
| Specs, schemas, registries; identity of components by annotation | `docs/core-design.md` "Specs, schemas and registries" |
| Repositories, transactions, events, caching | `docs/core-design.md` "Persistence and transactions", "Caching" |
| Ordering of operations on an object (`EntityLockManager`) | `docs/core-design.md` "Per-object turns" |
| State changes, FSM, `perform`/`handle`, failures, transition inputs | `docs/core-design.md` "State and the FSM" |
| Actions (`POST /{id}/{action}`, `@ActionType`) | `docs/core-design.md` "Actions: genuine and logical" |
| Processors, post processors, effects, caller effects, events | `docs/core-design.md` "The step pipeline" |
| Long running transitions, `DetachedRegistry` | `docs/core-design.md` "Detached transitions" |
| Deletes, finalizers, user delete | `docs/core-design.md` "Delete and finalize" |
| Runs and runnables: contracts in core (`runtime-base`), command log | `docs/core-design.md` "Runs and runnables" |
| Runtimes (`runtimes/`): specs, runtime, run lifecycle managers, credentials | `docs/runtimes-design.md` |
| Frameworks (`frameworks/`): listeners, monitors, watchers, step runs | `docs/frameworks-design.md` |
| Triggers (`trigger-base`, `triggers/`): actuators, firing, runs from templates | `docs/triggers-design.md` |
| Credentials and configuration providers | `docs/providers.md` |
| Files, stores, paths, uploads, ownership of folders | `docs/core-design.md` "Files and ownership" |
| On whose behalf operations run (owner context) | `docs/core-design.md` "Identity and ownership" |
| Authentication, tokens, user record, credentials, authorization rules (`@PreAuthorize`) | `docs/core-design.md` "Authentication and core identity", `docs/auth.md` |
| Audit trail: events, publishers, envelope, sinks, integrity, personal data | `docs/audit-design.md` |
| Entity metrics | `docs/metrics.md` |
| Console build and extensions | `docs/CONSOLE.md`, `docs/CONSOLE_EXTENSIONS.md` |

`docs/*-plan.md` files describe work not done yet (decided or proposed): they are not a description of the current code. Read the relevant plan only when working on it.
