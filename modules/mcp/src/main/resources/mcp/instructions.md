DigitalHub core: projects of entities (functions, workflows, tasks, runs, artifacts, dataitems, models, secrets, triggers, container images).
- Every object belongs to a project, has an entity type and a kind; `project` is always an argument.
- Versioned entities (function, workflow, artifact, dataitem, model, container image) keep a version per change: the latest is the most recently created, not necessarily READY. Check `status.state`.
- An object is addressed by `id`, or by key: `store://<project>/<entity>/<kind>/<name>:<id>` is that version, without `:<id>` the latest.
- Call `describe` before `create` and `perform`: it gives the kinds, their spec schema, the actions and the states.
- `perform` is the only way to change the state of an object: only the actions listed by `describe(entity, kind)`.
- A status may contain fields not in its schema; described fields are typed.
- `isError` means nothing was written: fix the call and retry. An object in ERROR means something was written and failed: work from that object, do not create it again.
- Runs and other work proceed on their own while their state is transient (`describe`): poll with `get`, backing off between polls, and after a few polls report the state to the user. Stop polling on a state that is not transient.
