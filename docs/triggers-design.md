# Triggers Design

A trigger is a **producer of runs**: on an event observed by its actuator, it creates a run of a task from a template, with the event as optional input. The trigger lifecycle and the run creation are in `trigger-base` (`modules/`); actuators are separate modules (`triggers/`: `trigger-lifecycle`, `trigger-scheduler`). Triggers use the core lifecycle described in [core-design.md](core-design.md).

The rules stated here are binding for code changes in triggers (see `AGENTS.md`).

## The trigger

The kind of a trigger is the name of its actuator (`lifecycle`, `scheduler`). Its spec (`TriggerBaseSpec`) names:

- the task to run (`task`, a task key) and its executable (`function` or `workflow` key);
- the `template`: the spec of the runs to create, processed for every event;
- what the actuator watches, in the spec of the actuator kind (ex. `key` and `states` for `lifecycle`, `schedule` for `scheduler`).

A trigger targets a task, it is not its child: trigger specs have no `@SpecOf`.

## Actuators

An actuator (`Actuator<S, Z, R>`, identified by `@ActuatorComponent(actuator)`) turns events into fires:

- `run(trigger)` starts watching: it registers a job (`TriggerJob`: trigger id, task, project, user) in its own store, ex. a JDBC job store for `lifecycle`, Quartz for `scheduler`;
- `stop(trigger)` stops watching: it removes the job. It is quick and idempotent;
- when an event matches a job, the actuator publishes a `TriggerExecutionEvent` with `FIRE` and a `TriggerRun`: the job, a timestamp and the **details** of the event (ex. `key`, `state` and the observed object as `input` for `lifecycle`; `schedule` for `scheduler`), plus the relationships of the job (ex. `CONSUMES` the observed object);
- `onFire(trigger, run)` contributes the actuator status of the fire (`R`).

Every actuator module declares the lifecycle manager of its kind: a `TriggerLifecycleManager` built on the actuator, with `@LifecycleManagerType(type = Trigger.class, kinds = <actuator>)`. `KindAwareTriggerLifecycleManager` only routes.

**Known issue (to fix):** the `lifecycle` actuator fires on `LifecycleEvent`s, breaking the core rule that processing is never driven by events (see [core-design.md](core-design.md) "Caller effect and events"). It is kept for now; the actuator will be reworked. Do not add other work driven by `LifecycleEvent`s.

## Lifecycle

```
CREATED | STOPPED | ERROR  -(RUN)->   RUNNING    actuator.run
RUNNING                    -(FIRE)->  RUNNING    input TriggerRun, actuator.onFire
RUNNING                    -(STOP)->  STOPPED    actuator.stop
CREATED | RUNNING | STOPPED -(ERROR)-> ERROR
any                        -(DELETE)-> DELETED   actuator.stop
```

Callers can invoke `RUN` and `STOP` (actionable); `FIRE`, `ERROR` and `DELETE` are performed by core only (see "What callers can invoke" in `docs/core-design.md`).

There is no `DELETING`: stopping the actuator in the logic of the transition to `DELETED` is quick and idempotent, and a trigger owns nothing else.

## Firing

`TriggerListener` receives the `TriggerExecutionEvent`, reads the stored trigger and performs `FIRE` with the `TriggerRun` as input, on behalf of the user of the job (the trigger owner, with the full identity rebuilt by `UserAuthenticationManager`). A firing that starts with no trace (ex. a `scheduler` job, observed as `trigger.fire`) starts its own: one trace per firing, carried to the `FIRE` and to the run it creates (the listener hands the current observation over to its own pool).

`FIRE` is a self loop on `RUNNING`: it records the fire on the trigger. The run is created by the caller effect of `FIRE`, after the trigger turn is released (it works on another object):

1. the template is processed with the details of the event (`TemplateProcessor`, Mustache): the event is the optional input of the run;
2. the run spec is the processed template, plus the task and the function or workflow of the trigger;
3. the run kind is the run kind whose `@SpecOf(Task)` is the task kind, exactly one, otherwise the fire fails;
4. the run carries the relationships `PRODUCEDBY` the trigger plus those of the job, and the fire in its status (`trigger`: the `TriggerRun`, merged with the actuator status);
5. the run is created as `BUILT` through the run service, then `RUN` is performed through the run lifecycle manager.

A failed run creation is logged: the trigger keeps running and fires again on the next event.
