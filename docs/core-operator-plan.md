# Plan: compositions, an operator and a Run custom resource in digitalhub-core

_Status: draft, under revision · 2026-11-30 · Written against digitalhub-core `main` at `7b87782b0`, facts checked at `0af496d8f`_

This is a brief for implementing a change in digitalhub-core (core), this repository. It records a design agreed in discussion with the core maintainer.

Before anything else, read:

- `AGENTS.md`. Its rules are binding. Three of them shape how this plan is carried out: ask before a change that spans more than one module, warn before touching `/api/v1/**`, and ask before adding tests for new code.
- `docs/core-design.md`, sections "Runs and runnables" and "Per-object turns".

Statements below are marked **Decided** when the maintainer stated them, and **Suggested** when they are a proposal for how to do it. Names of new classes are suggestions throughout. §8 lists what to ask the maintainer.

---

## 1. The problem

The pipeline today is:

```
run (runtime)  ──1:1──►  runnable (framework)  ──1:N──►  Kubernetes resources
```

The last step is the flaw. A framework both translates a runnable into Kubernetes resources and applies them, in one method, and keeps no record of the set it produced. Evidence in `frameworks/framework-k8s`:

- `K8sServeFramework.run` builds and creates, in sequence, a Deployment, a Secret, a ConfigMap, volume claims and one or more Services. `K8sJobFramework.run` does the same around a Job. The built objects are copied into the runnable's `results` map for information, not as a desired state.
- `results` is not only that copy: it is also how observed status reaches the runtimes. The Argo monitor merges the workflow into it, the Hera and KFP runtimes read `results.workflow` to map the run status, the KubeAI runtime reads the model status from it.
- To observe a runnable, the monitor builds the objects again only to learn their names: `deploymentFramework.get(serveFramework.buildDeployment(runnable))` in `K8sServeMonitor.refresh`.
- `delete`, `stop` and `resume` rebuild as well.
- The volume claim creation is repeated in five frameworks: job, deployment, serve, Argo and Ray.
- Updates replace whole objects: `replaceNamespacedService` and `replaceNamespacedDeployment` in the serve framework.
- Not every resource of a run is created by its framework: the Envoy gateway component creates and deletes custom resources for serve runs from processors (`ServiceRunningProcessor`, `ServiceDeletedProcessor`, calling `K8sCRFramework` directly).

Consequences:

1. **Cost.** Every operation and every observation re-derives the whole set.
2. **Not reproducible.** A rebuild uses whatever configuration, templates and defaults are current, not the ones in force when the resources were created. The result can differ from what is running.
3. **No reconcile.** Core has actors (listeners perform commands) and observers (monitors and watchers report). It lacks the third role: "the command deployed A, I see B, do something about it". Without a stored A there is nothing to reconcile against.

---

## 2. Target

```
run (runtime)  ──1:1──►  runnable (framework)  ──1:1──►  composition  ──(operator)──►  Kubernetes resources
```

| Piece | Job |
|---|---|
| **Runtime** | Unchanged. Builds a runnable from a run. Its view stays simple and explicit |
| **Runnable** | Unchanged in role: the wanted definition of the whole run, one per run, target of commands |
| **Framework** | Translates a runnable into a composition, and applies its own meaning to each command. Maps what is observed back to a runnable state. Does not call the Kubernetes API for the resources of a run |
| **Composition** | One object per runnable: the explicit set of Kubernetes resources that act together to fulfil it. Stored in the core store |
| **Operator** | Applies a composition and reconciles its resources. Inside core, called directly by the framework side, behind a clear boundary |
| **Reconciler** | One per resource kind, holding the logic for that kind |
| **Run custom resource** | Optional layer (§6). Makes the composition and its ownership visible in the cluster |

All of the above is **Decided** in substance. How each is represented in code is **Suggested**.

---

## 3. Rules

These hold in every stage. All **Decided** unless marked.

**Source of truth**

- R1. The core store is the source of truth and stays so. The custom resource, when present, never is.
- R2. Core decides what each representation holds: the store, the custom resource and the cluster. What is kept for a sensitive member (for example a description of a set of credentials instead of their values) is a design choice inside core, invisible from outside.

**Commands**

- R3. Commands (`RUN`, `STOP`, `RESUME`, `DELETE`) are on the runnable, never on the composition or the custom resource. The ledger (`RunnableOperationRegistry`), the per-runnable turn and the listener as the actor keep their contracts as described in `docs/core-design.md`.
- R4. The framework owns the meaning of a command for its shape. Today `STOP` on a deployment (deployment framework) is zero replicas; `STOP` on a job is its removal, and so is `STOP` on a serve run (the serve framework deletes its resources; scaling to zero is commented out). The framework expresses that by updating the composition. The operator sees only a composition to bring about. Commands hold nothing of interest to the operator.
- R4b. The listener never writes in flight (`docs/core-design.md`, "Runs and runnables"): the runnable store only receives outcomes, after acting. An interrupted action is recovered by performing the open command of the ledger again. Where this plan needs state while a command is in progress, it lives in the ledger entry, never in the store.

**Boundary**

- R5. The framework does not perform Kubernetes calls for a run's resources. The operator does not know runnable types or runtimes.
- R6. The operator is not generic. It handles the closed set of kinds the Kubernetes frameworks manage today (jobs, deployments, services, secrets, config maps, volume claims) plus the kinds the other framework modules bring (custom resources, Ray, Argo, the image builders). Each kind has its own reconciler. A custom resource has its own reconciler.

**Reconcile**

- R7. Only what the framework made explicit in the composition is reconciled. Everything else on a live object is left alone: fields set by the API server, by admission or by other controllers are not core's.
- R8. A reconciler holds the logic for its kind and is free in what it does. It may do nothing, it may put a resource back, and it may change the stored state when the design of that kind says so. It is not limited to re-aligning the cluster with a fixed desired state.
- R9. The operator never changes the state of a run. Only the run's state machine does. What a reconciler cannot or should not repair is reported as an observation, through the existing path (`RunnableChangedEvent`).
- R10. A runnable with a pending command is not reconciled; the listener publishes the outcome. Nothing is reconciled after a `DELETE`. Runnables in a final state are not reconciled. Final is per runnable type (`isFinal()`): the job and image builder runnables count `COMPLETED` as final, the base runnable does not.

**Ownership**

- R11. Every member of a composition is either owned by the run or referenced by it. A referenced member is never created, changed or deleted by the operator on behalf of the run. The `shared_volume` type is the existing case: in core it means "shared between runs".
- R12. No dependency graph between members. Members are applied in the fixed order the frameworks use today. Nothing in this plan adds dependencies, or changes a composition's structure for any reason other than a command.

**Custom resource**

- R13. The operator does not require the custom resource definition. It works from the local view (the stored composition) alone. That mode comes first and is what removes the one-to-many flaw (§4, §5).

---

## 4. Stage 1: the composition, local view

Goal: 1 → 1 → 1, with no behaviour visible from outside changing. No custom resource. No reconcile yet.

### 4.1 Model

**Suggested.** A `Composition` belongs to one runnable id and lists `Member`s. A member carries:

| Field | Purpose |
|---|---|
| Kind and name | Identify the resource |
| Role | `main` or `secondary`. Exactly one main member: it is the one whose status becomes the runnable's state (a Job completes, a Deployment never does) |
| Ownership | `owned` or `referenced` (R11) |
| Definition | What the framework rendered for this member, in the form core chooses to keep (R2) |
| Failure rule | Whether a failure to create this member fails `RUN`. Today main resources fail and secondary ones are logged on delete; keep today's behaviour per kind |

The composition is persisted with the runnable in the core store.

### 4.2 Split the frameworks

For each framework, starting with serve and job in `framework-k8s`:

1. Extract the translation: runnable in, composition out. The existing `build*` methods on `K8sBaseFramework` and its subclasses are that code already; what changes is that their output is collected into a composition and returned, not applied.
2. Move the Kubernetes calls of `run`, `stop`, `resume` and `delete` behind the operator.
3. Express `STOP` and `RESUME` as a change to the stored composition (R4).
4. Make the monitors read the stored composition to find and read the children. No rebuild to observe.
5. Remove what becomes dead: the repeated volume claim code, and the copies of built objects in `results` once nothing reads them. `results` stays as the channel of observed status to the runtimes (§1).

The listener stays the actor. Within the turn and under the ledger entry it asks the framework for the composition, records it in the ledger entry (R4b), hands it to the operator, then stores the outcome together with the composition and publishes it, as it does today.

### 4.3 Operator, first version

**Suggested** interface, in terms of what it does:

- apply a composition: create or update its owned members in order, and delete owned members that were in the previous composition and are not in the new one;
- delete a composition;
- read the members of a composition as they are in the cluster.

A crash must leave nothing unknown behind. Within the rules already in place (R4b):

- the composition being applied is recorded in the ledger entry of the command before any member is created in the cluster, never in the store. An interrupted command is performed again from the ledger with the same composition, not with a new translation: it is not re-derived with the configuration of the moment;
- the store receives the composition with the outcome, after acting;
- a member leaves the stored composition only after its deletion is confirmed (for the main member, the monitor's confirmation that it is gone, as today).

Dispatch per kind (R6) is already in place in this stage, even if every reconciler only applies and deletes.

### 4.4 Runnables that already exist

Runnables stored before this change have no composition. On the first command or observation of such a runnable, the framework translates it once, the composition is stored, and the existing children are adopted as its members. This must not re-create or restart anything.

### 4.5 Exit

- No framework method builds Kubernetes objects in order to observe, stop, resume or delete.
- A run's resources are those listed in its stored composition and no others.
- Run lifecycle behaviour is unchanged, including retries, restart of open commands and deletion waiting for the runnable to be gone.

---

## 5. Stage 2: reconcile

Goal: fill the gap between actors and observers.

### 5.1 What triggers it

The existing signals: informer events on children, and the monitor pass. No new trigger is required by this plan.

Today the informers (`K8sWatcher`) cover pods, jobs and deployments only. Services, secrets, config maps and volume claims send no event: a change to one of them is seen only by a monitor pass that reads it (Q12).

### 5.2 What happens

For a runnable that is eligible (R10), the operator hands each member, with its stored definition and its live object or its absence, to the reconciler for its kind. The reconciler decides.

**Suggested** set of outcomes for a reconciler:

| Outcome | Effect |
|---|---|
| Nothing to do | — |
| Bring the member to this definition | The operator applies it. The definition may be the stored one or a new one the reconciler produced (R8); a new one follows R4b: stored with the outcome, never before applying (recovery of an interrupted reconcile: Q16) |
| Cannot repair | Reported as an observation (R9) |

Reconcilers return decisions; the operator, holding the turn, does the writing. This is the same discipline core applies to transition logic and processors.

### 5.3 How members are brought back

A live object never equals a rendered one: the API server fills defaults, admission may mutate, controllers write their own fields. So the operator must not read, compare whole objects and replace. The existing code does replace in places (`replaceNamespacedService` in the serve framework).

**Suggested:** server-side apply with core as the field manager. It sets only what core rendered (R7), is a no-op when nothing core owns has changed, and a no-op produces no new event, so reacting to child events cannot loop. Confirm the mechanism with the maintainer (§8).

### 5.4 Per-kind logic

Each reconciler encodes what is right for its kind. Two that need care, as illustrations of why the logic is per kind and not generic:

- A job that completed and is no longer in the cluster must not be run again.
- A volume claim that disappeared is not re-created as if nothing happened; its data is gone.

### 5.5 Exit

- An owned member removed or changed by hand, on a live runnable with no pending command, is handled by its reconciler without a user command.
- No run changes state because of a reconcile, except through an observation its state machine accepts.
- Reconcile never acts on a runnable with a pending command, after `DELETE`, or in a final state.

---

## 6. Stage 3: the Run custom resource

Optional layer on top of stages 1 and 2 (R13).

### 6.1 Purpose

**Decided.** Three things, and only these:

1. Keep owner references, so the resources of a run have an explicit owner in the cluster.
2. Make the composition explicit for system administrators.
3. Enable cleanup without core.

### 6.2 Shape

- One custom resource per runnable, one to one with the runnable in the store.
- It carries the composition and the ownership: which resources make up the run, their role, whether they are owned or referenced, and their observed status. It does not carry everything the runnable holds. Sensitive content is not in it; a secret is a member, and its data stays in the Secret and in the store (R2).
- **Suggested:** a schema that does not depend on any runtime or runnable type, so that core instances of different versions can share one definition.
- Owned members get an owner reference to it. Referenced members do not: an owner reference on a shared volume would delete it with the run.

### 6.3 Behaviour

- The operator monitors the custom resource, as well as the children.
- Core writes it from the store. It is not an editing surface: a system administrator can remove it, and is not expected to edit it. Edits are not commands (R3).
- Removal by a system administrator is a cleanup from outside. The cluster's garbage collection removes the owned children. Core must not re-create the resource; it reports the removal as an observation and the run's state machine decides. **Suggested**; confirm (§8).
- With the resource present, deleting a run's resources is the deletion of the custom resource, followed by the existing confirmation that the main resources are gone.
- Members the custom resource cannot own (cluster-scoped, or in another namespace) are deleted explicitly, as today.

### 6.4 Without the definition

When the definition is not installed, the operator runs as in stages 1 and 2: no owner references, child events routed by labels as `K8sWatcher` does today. Nothing else changes.

### 6.5 Exit

- With the definition installed: every live runnable has its custom resource; `kubectl` shows the composition; removing the custom resource removes the run's owned resources and nothing referenced; core reports it and does not resurrect it.
- Without it: stages 1 and 2 behave as before.

---

## 7. Out of scope

- **The runtime side.** Runtimes keep producing one runnable per run. A runtime producing a collection of runnables is not the way to compose: it breaks the per-runnable turn, the single pending command and deletion waiting for the runnable. Whether the runtime-side view should gain expressivity, and how, is a separate question.
- **Dependencies between members** (R12).
- **Credential rotation.** The operator is where it would later live, if it is needed and cannot be handled by the workloads themselves through workload identity. Not part of this plan.
- **More than one core instance.** The ledger and the lock manager assume a single instance; so does this.
- **The run state machine and the public API.** Neither changes.
- **New resource kinds** for specific features. They become one more member kind with its reconciler once this is in place.

---

## 8. To settle with the maintainer

| # | Question | When |
|---|---|---|
| Q1 | Where the composition is persisted: with the runnable, or in its own table | Before stage 1 |
| Q2 | In which module the operator and the reconcilers live, and how other framework modules (Ray, Argo, the image builders) contribute reconcilers for their kinds | Before stage 1 |
| Q3 | What is kept in the store for sensitive members (R2) | Before stage 1 |
| Q4 | Order of migration across frameworks. Suggested: serve and job first, then deployment, custom resource, then the other modules | Before stage 1 |
| Q5 | Which keys of `results` are only copies of built objects (to drop once the composition carries them) and which are observed status read by runtimes (Hera, KFP, KubeAI: to keep), and whether anything outside core reads them | During stage 1 |
| Q6 | The apply mechanism (§5.3) | Before stage 2 |
| Q7 | Per kind, what its reconciler does on a missing or changed member | During stage 2 |
| Q8 | Group, kind and scope of the custom resource; who installs the definition | Before stage 3 |
| Q9 | Behaviour when the custom resource is removed while core is running (§6.3) | Before stage 3 |
| Q10 | Tests: `AGENTS.md` requires asking before adding tests for new code. `K8sRunnableListenerTest`, `RunLifecycleManagerDispatchTest` and `RunnableMessageDispatcherTest` exist and cover the paths this plan touches | Each stage |
| Q11 | The Envoy gateway custom resources, created and deleted outside the framework (§1): a member of the serve composition, or something else. Needed for the stage 1 exit ("no others") | Before stage 1 |
| Q12 | Changes to members without informers (services, secrets, config maps, volume claims): more informers, or monitor passes reading every member | Before stage 2 |
| Q13 | Observation reads of objects that are not members (pods created by controllers, events, logs, metrics): still read by the monitors, or through the operator (R5) | Before stage 1 |
| Q14 | Adopted compositions (§4.4) are rendered with the configuration of the moment: whether stage 2 applies them (a changed pod template restarts the workload) or reconciles them for presence only until a command translates them again | Before stage 2 |
| Q15 | Generic custom resources (`K8sCRFramework`) take their group, version and kind from the runnable: one reconciler for all of them, or per kind (R6) | Before stage 1 |
| Q16 | A reconcile that writes is not a command and has no ledger entry: whether an interrupted one is simply redone by the next signal (the stored composition is unchanged until the outcome), or needs an entry | Before stage 2 |
