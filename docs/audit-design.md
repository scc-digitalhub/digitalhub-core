# Audit Trail Design

This document describes the audit trail of DigitalHub Core: what producers publish, what core adds, how records travel to storage, the format consumers rely on, and how the trail stays tamper-evident and compatible with GDPR and the EU AI Act.

The rules stated here are binding for code changes (see `AGENTS.md`): a change of behavior in these areas must be agreed and then documented here.

Status: implemented.

Scope: the client API in `modules/commons`, the pipeline and the file sink in `modules/component-audit`, the sinks in `providers/` (`audit-jdbc`, `audit-s3`), and every producer in core, providers and runtimes.

## Overview

```
producer (any module)          core (component-audit)                                  sink (one, chosen by the admin)
─────────────────────          ───────────────────────────────────────────────        ────────────────────────────────
AuditPublisher.publish(event)
  └─ in the caller's thread:
     build AuditRecord ──────▶ [bounded audit channel] ──▶ listener (1 thread)
     (sender, initiator,                                    ├─ hash chain, checkpoints
      trace, project)                                       │
                                                            └─ sink.write(record) ──▶ file (default) | jdbc | s3
```

Three parts, each with one owner:

- the **event** says what happened: built by the producer, which knows the operation and its outcome;
- the **envelope** says who, from where, when, in which trace: built by core, which the producer can neither forge nor forget;
- the **sink** stores: chosen by the admin, it decides how to buffer and write.

## The event

An `AuditEvent` describes one operation on one target. It is defined in `modules/commons`, so every module, provider and runtime can publish without new dependencies.

```java
public record AuditTarget<C>(Class<? extends C> type, String id) implements Serializable {}

public class AuditEvent<T extends Serializable, E> {
    String type;
    AuditTarget<E> target;
    String result;
    T payload;
}

public class EntityAuditEvent<T extends Serializable, E extends BaseDTO> extends AuditEvent<T, E> {
    String kind;
}
```

Every field is required: an event with nothing to add carries an empty payload record. Events and targets are immutable, in `it.smartcommunitylabdhub.commons.audit`, and their constructors reject a missing field (blank strings included): the producer gets the error while building the event, before publishing.

- **`type`**: the stable name of the event (`entity.create`, `secret.read`, `token.issue`). It is the identity of the event for sinks and consumers, independent of Java class names. Types are generic where the operation is generic (`entity.create` for every entity, with the entity in the target).
- **`target`**: what the operation acted on, as class and id. The name follows CADF: in audit and authorization vocabulary the *subject* is the actor, which is in the envelope. Any class can be a target of an `AuditEvent`; the target of an `EntityAuditEvent` is an entity, and the event also carries its kind. An operation on an object not stored yet (an upload before create) targets that object by type and id (see "File events").
- **`result`**: the outcome of the audited operation, as a free string (`ok`, `error: <message>`, `rejected: <reason>`). It answers "did it happen", never "what did the operation report": a run reporting COMPLETED through a rejected callback has result `rejected`, and COMPLETED goes in the payload.
- **`payload`**: what else describes this operation, as a serializable value. Its content is decided per event type.

**Types are not validated.** The publisher does not check `type` against the actions or FSM events of the entity: most audit events are not lifecycle actions (create, upload, credentials), attempts that do not match the declared actions are exactly what must be recorded, and registries only register ("Specs, schemas and registries" in [core-design.md](core-design.md)).

### Rules for producers

- **Publish where the operation happens**, in the service or lifecycle that performs it, not at entry points (REST controllers, MCP tools). One action reached through REST, MCP or an internal caller is one event. How the request arrived is a fact of the envelope.
- **Publish once the outcome is known**, so that `result` is true. Services are not transactional, so no outer transaction can roll back after the event.
- **No personal data** in payload or result: ids only. An error message naming a user leaks.
- **No secret values, no bearer material** (presigned URLs, tokens, credentials): record what was granted (path, scopes, expiry), never the grant itself.
- **No action input**: inputs are user data and end up in the resulting object anyway.
- **Publish at entry points of actors, not inside the machinery**: processors, effects and FSM steps are not actors. A request (user, agent) or a callback is one event, whatever steps run inside it.
- Do not publish internal bookkeeping (status writes for progress or metrics).

### Publishers

```java
public interface AuditPublisher {
    void publish(AuditEvent<?, ?> event);
}

public interface EntityAuditPublisher<D extends BaseDTO> {
    Class<D> getType();
    <T extends Serializable> void publish(String type, D dto, String result, T payload);
}
```

`publish()` never throws and never fails the caller: an event that can not be recorded is logged.

The entity publisher, one per entity type, builds the `EntityAuditEvent` from the DTO (target class and id, kind) and passes the DTO's project to the envelope.

## The envelope

Core wraps every event into an `AuditRecord`. Everything in it is read in the caller's thread, inside `publish()`, before the record is handed off: the security context and the current span are bound to the thread and are gone past the handoff.

```java
public record AuditRecord(
    String id,
    Instant timestamp,
    String instance,
    AuditSender sender,
    AuditInitiator initiator,
    AuditTrace trace,
    @Nullable String project,
    AuditEvent<?, ?> event
) {}
```

- **`id`**: a UUIDv7, the identity of the record. Sinks use it to make retries idempotent and consumers to deduplicate.
- **`timestamp`**: when the event was published. Informational: wall clock, millisecond ties, it can go back on clock adjustments. It is not an ordering key.
- **`instance`**: the core installation, `application.name` (`DH_NAME`): the stable name the admin gives the platform (ex. `dev-platform`), also carried as a label by its Kubernetes workloads. Core runs as a single replica: a replica id is added when core runs as many.
- **`sender`**: the class that called `publish()`, fully qualified with any proxy suffix stripped, and its package. Found by walking the stack to the first frame outside the audit package (about a microsecond, independent of the stack depth). The producer does not pass it and can not fake it.
- **`initiator`**:
  - `actor`: the real user who asked (`DelegatedSecurityContext.getActor()`, see "Identity and ownership" in [core-design.md](core-design.md)); on asynchronous paths, where no user asked, the owner;
  - `owner`: on whose behalf the operation runs, the current authentication;
  - `flow`: how the actor's credential was verified at the boundary (`UserAuthentication.getFlow()`: `token` for a core access token, `exchange`, `oidc`, `pat`, `basic`), read with the actor (`DelegatedSecurityContext.getActorAuthentication()`); `internal` for identities built within core (asynchronous paths). The client is not recorded for now;
  - when core runs open: `anonymous` for actor, owner and flow;
  - an authentication that is not a core identity (no opaque id): `unknown` for actor, owner and flow, never its name;
  - with no authentication at all (startup, schedulers): `system` and `internal` (flow).

  Actor and owner are **opaque user ids**, never usernames (see "Personal data").
- **`trace`**: trace and span id (W3C trace context) of the current span, from Micrometer Tracing. **Core owns its traces**: the trace context sent by a client (`traceparent`, `tracestate`, `baggage`) is hidden from the observation filter (`TraceContextFilter`, before it), so every request starts a trace of its own and no client can choose the trace of its records, or make unrelated operations look linked. Nothing is exported, so the clients' own traces lose nothing. Work handed to executors and channels keeps the trace. With no current span, the publisher starts a fresh trace: the trace is always present.

  How the trace travels (configured in `AsyncConfig` and `application.yml`): the thread pools, the `taskScheduler` and the detached executions of lifecycles (`DetachedOperations`, retries included) carry **only** the trace of the submitting thread into their tasks (its span and current observation, so that observations opened later continue it), never other thread state (the security context is handed over explicitly, as before); Spring Integration channels carry it as a `traceparent` message header (`spring.integration.management.observation-patterns`), delayed messages included. Periodic tasks keep the trace of the thread scheduling them for every run: they are scheduled at startup, with no trace, never from a request. Work that starts without a trace opens its own observation per **unit of work**, so that its events share one trace: the refresh of one runnable by a monitor or a watcher is a unit, a loop over many runnables is not ([frameworks-design.md](frameworks-design.md)); every command resumed by a runnable listener at startup, every firing of a scheduled trigger ([triggers-design.md](triggers-design.md)), every detached entry recovered after a restart, and every run of a `@Scheduled` job (observed by Spring Boot) is a unit too. Work that continues later keeps its trace: the retries of a runnable command continue the command's trace. Trace ids do not depend on sampling: the sampling probability (default 0) only decides which spans are recorded, and no exporter is configured. Events of one request share the trace; runtime callbacks arriving later are new requests and are related to earlier events by target (the run id), not by trace.
- **`project`**: the project of the event, from the entity publisher. The only nullable field: events with no project (login, token exchange) have none, and a placeholder would collide with project names.

## Transport and delivery

The transport is internal to core: a bounded Spring Integration `QueueChannel`, drained by a single listener thread. `AuditPublisher` is the only entry; nothing else can write to the channel or read from it.

- **Full channel**: `publish()` waits up to `offer-timeout` (50 ms by default), then drops the record and logs it at error level. The capacity of the channel absorbs bursts; the timeout only covers a momentarily full channel. A stalled sink (a database not answering) fills the channel, and from then on every audited operation pays the offer timeout: it stays short, and a stuck pipeline never stops core.
- **At most once**: the listener hands each record to the sink once and never redelivers. The sink handles it as it sees fit: it may retry only when a retry can not duplicate (for example by record id as primary key). Records can be lost (crash, full channel, failing sink): every loss is logged with record id and type. There is no outbox: persisting before the handoff would put a synchronous write in every caller's path.
- **Listener failures**: a record that can not be sealed (a payload without canonical form, a failure inside the listener) is logged with its id and type and skipped; a checkpoint that can not be emitted (ex. signing) is logged and attempted again at the next cadence. The listener never stops on a record. Should its thread die anyway, the publisher is closed: records are dropped at once (logged), never waited for.
- **Order**: only causal order exists and is kept. Events published by the same thread, and events on the same target published inside its turns (`EntityLockManager`, "Per-object turns" in [core-design.md](core-design.md)), reach the sink in publish order. Concurrent events have no defined order, and none is invented: there is no sequence number. Consumers relate events by trace (causality across asynchronous work) and target.
- **Shutdown**: for `drain-timeout` the publisher keeps accepting and the listener keeps writing, so that work still running in the pools (effects, detached executions, stopped after the lifecycle) records its outcome; then the publisher closes (later records are dropped and logged), what is still queued is dropped (logged with its count), the chain is closed (see "Checkpoints") and the sink's `flush()` is called. A shutdown takes at least `drain-timeout`.

**No filter.** What core records is decided by its developers, through the sources that publish (see "Events recorded"), not by configuration: every published record reaches the sink. Whoever collects the trail selects what they keep in their own system.

## Sinks

**One sink runs**, chosen by the admin (`audit.sink.type`). Records are written once, in one place.

```java
public interface AuditSink {
    void check() throws Exception;
    void write(AuditEntry entry) throws Exception;
    void flush() throws Exception;
}

public record AuditEntry(
    AuditRecord record,               // the envelope
    Map<String, String> attributes,   // every CloudEvents attribute, in output order, chain attributes included
    byte[] data,                      // the canonical payload (JCS), as hashed
    byte[] json                       // the structured CloudEvent, as written by the file sink
) {}
```

The listener serializes, hashes, chains and signs; the sink only persists what it receives. Serialization runs once per record and every sink writes the same output.

- **`check()`** runs at startup and probes the store without writing records. With audit enabled, a failing check stops the startup: core does not run with an audit trail it can not write.
- **`write()`** runs in the listener thread, one entry at a time, in chain order. Buffering and batching are the sink's choice, by the needs of its store. A sink that buffers owns the records in its buffer: losing them is the sink's loss. A failing write is logged with the record id; core keeps running.
- **`flush()`** runs at shutdown, after the channel is drained.

Sinks write the output of `AuditRecordSerializer` (see "Format"), never a format of their own.

| sink | |
|---|---|
| **file** (`component-audit`, default) | Append only, one structured CloudEvent per line (JSON Lines). Rotates **only on checkpoints**: at the first checkpoint after the current file passes the configured size (`rotate-size`, MB). The sink never triggers a checkpoint. Every file is one segment, verifiable on its own, named `<chainid>-<segment>.jsonl` (segment zero padded): name order is chain order, retention deletes from the oldest name. Each start writes new files, never appending to those of a previous chain. A write that fails (ex. disk full) may leave a partial line: the damaged file ends there, and the next write opens a new segment, which starts mid-chain (the lost record shows as a gap). Default directory `./data/audit` (`AUDIT_FILE_PATH`), next to the default database: mount a volume there. `check()` creates the directory and checks a file can be created and opened for append in it. |
| **jdbc** (`providers/audit-jdbc`) | Its **own datasource only**, never core's database: missing settings fail the startup. One row per record in a table **created by the admin**, laid out as the compact format of CloudEvents (see "jdbc sink"). One auto-committed insert per record, no buffer. `check()` connects and checks the table and the insert permission with a rolled back insert. |
| **s3** (`providers/audit-s3`) | Its **own client and credentials**, never the files stores or the credentials of users. One gzip JSON Lines object per checkpoint segment, the lines of the file sink (see "s3 sink"). Records wait in memory until the checkpoint that closes their segment. `check()` writes an empty marker object. |

Audit is never written to application logs: they are configured and read for other purposes, by other people.

### jdbc sink

The table follows the [compact format of CloudEvents](https://github.com/cloudevents/spec/blob/main/cloudevents/working-drafts/cloudevents-compact.avsc): the context attributes as columns, the extensions as one object, the data as written. No shared SQL schema for CloudEvents exists; storage products map attributes to columns of their own. Fixed values are not stored: `specversion` is `1.0`, `datacontenttype` is `application/json`, there is no `dataschema`.

| column | content |
|---|---|
| `id` (primary key), `source`, `type`, `subject` | the attributes |
| `time` | the time attribute, as timestamp with millisecond precision: formatted back with `ISO_INSTANT` it is the attribute as written |
| `extensions` | every extension attribute of the record (`actor`, `owner`, `authflow`, `project`, `instance`, `kind`, `result`, `traceparent`, `chainid`, `prevhash`, `dssematerial`) as one JSON object of strings. Key order does not matter (`jsonb` changes it): the extension digest reads a fixed list, and the structured event of the file sink is rebuilt byte for byte by writing the extensions in that order |
| `data` | the canonical payload as text, **never `json`/`jsonb`**: those reorder keys and normalize numbers, and the stored data would no longer match its digest. Queries cast it when reading |
| `chainid`, `project`, `actor` | copies of the extensions, for indexes: segments for retention, per project export, "what did this user do" |

The sink does not create the table: core's audit user should only insert, never update, delete or alter, so that not even core can rewrite the trail (the chain detects rewrites, permissions prevent them). Readers use another role; only the retention job deletes, by whole segments.

PostgreSQL:

```sql
CREATE TABLE audit_records (
  id          VARCHAR(36) PRIMARY KEY,
  source      VARCHAR(512) NOT NULL,
  type        VARCHAR(255) NOT NULL,
  subject     VARCHAR(1024),
  time        TIMESTAMP(3) WITH TIME ZONE NOT NULL,
  extensions  JSONB NOT NULL,              -- or TEXT
  data        TEXT NOT NULL,               -- never json/jsonb
  chainid     VARCHAR(36) NOT NULL,
  project     VARCHAR(255),
  actor       VARCHAR(255) NOT NULL
);
CREATE INDEX audit_records_time ON audit_records (time);
CREATE INDEX audit_records_chainid ON audit_records (chainid);
CREATE INDEX audit_records_project ON audit_records (project);
CREATE INDEX audit_records_actor ON audit_records (actor);
-- optional: CREATE INDEX audit_records_extensions ON audit_records USING GIN (extensions);

GRANT INSERT ON audit_records TO dhcore_audit;     -- core
GRANT SELECT ON audit_records TO audit_reader;     -- readers
```

H2 (development): the same table with `extensions` and `data` as `CHARACTER LARGE OBJECT` (an H2 `JSON` column stores a string parameter as a JSON string, not as the object).

Configuration: `audit.sink.jdbc.url`, `username`, `password` (`AUDIT_JDBC_URL`, `AUDIT_JDBC_USERNAME`, `AUDIT_JDBC_PASSWORD`), `table` (`AUDIT_JDBC_TABLE`, default `audit_records`, a name or `schema.name`). The driver comes from the url: PostgreSQL and H2 are in the image. The pool is private (2 connections, connection timeout 5s, statement timeout 10s), never a bean: core's database is never touched. The url is never logged (it may carry credentials).

### s3 sink

Objects can not be appended: a segment is written whole, when the checkpoint that closes it arrives. **One object per checkpoint segment**, the lines of the file sink compressed with gzip:

```
<prefix><yyyy>/<mm>/<dd>/<chainid>-<segment>.jsonl.gz      date (UTC) of the closing checkpoint
```

Key order is chain order (dates only grow), date folders are the partitions of query engines (Athena, Trino, DuckDB read `.jsonl.gz`). Every object ends with its checkpoint and is verifiable from it, as a file; a downloaded object, decompressed, is a segment of the file sink. Objects carry `Content-Type: application/gzip` and no `Content-Encoding` (clients would decompress on download, and the verified bytes would not be the stored ones). Each deployment uses its own `prefix`.

- **Loss**: a crash loses the records since the last checkpoint, at most `checkpoint-interval` or `checkpoint-every`: the window in which the end of the chain is unprotected anyway. Fewer objects (one per interval when idle, about 1440 a day at 60s: idle checkpoints are the cadence that detects truncation) means a longer interval, chosen by the admin. A deployment that can not lose that window uses the file sink on a volume, synchronized to the bucket outside core.
- **Uploads that fail** are kept in memory and retried at the next checkpoint, oldest first: same key, same content, so the retry is idempotent. At most 10 segments wait; past it the oldest is dropped, logged with its key and records. An upload blocks the listener for at most 30s (the queue absorbs meanwhile). At shutdown the segment of the closing checkpoint is uploaded.
- **Permissions**: core's credentials get `s3:PutObject` on `<bucket>/<prefix>*` only: no read, list or delete. PutObject can still overwrite a key, so the bucket should use **Object Lock** (versioning, retention in governance or compliance mode): an overwrite only adds a version, and no segment can be destroyed, not even with core's keys. `check()` proves credentials, bucket and permission by writing the empty marker `<prefix>.check` (not a record).
- **Retention**: lifecycle rules of the bucket, by prefix and age, not shorter than the Object Lock retention. Whole objects are whole segments: what remains verifies from the oldest checkpoint present.

```json
{ "Version": "2012-10-17",
  "Statement": [{ "Effect": "Allow", "Action": ["s3:PutObject"], "Resource": ["arn:aws:s3:::<bucket>/<prefix>*"] }] }
```

Configuration: `audit.sink.s3.bucket` (required), `prefix` (default `audit/`), `endpoint` (MinIO and other stores; empty for AWS), `region`, `path-style`, `access-key`, `secret-key` (`AUDIT_S3_*`). Without keys the default credentials chain of the SDK is used (workload identity, instance roles, environment): the better choice where available.

## Format

The output follows **CloudEvents 1.0**: the model is ours (event and envelope), the structure is the CloudEvents attributes, the representation is chosen per sink. The canonical representation is structured JSON. `AuditRecordSerializer` defines it once; every sink writes the same thing, and consumers can rely on it. It is our own writer on Jackson, not the CloudEvents SDK: the digest covers exactly the bytes written, which a library re-serializing `data` would not guarantee. The output is standard: any CloudEvents SDK reads it.

**`data` is canonical JSON** (RFC 8785, JCS): keys sorted by UTF-16 code units, strings escaped as the RFC defines, no whitespace. The canonical bytes are hashed and written as they are, so verification never depends on how a writer formats the payload, in any representation. Payloads carry no non-integer numbers: a payload holding one is rejected (logged, not recorded), since their canonical form is not worth its cost for ids, names and counts. Integers are limited to ±(2^53−1), the range JSON numbers carry exactly (I-JSON, RFC 7493): a larger one is rejected too. A canonical payload larger than `max-payload-size` (1 MB by default) is rejected the same way.

| CloudEvents attribute | from |
|---|---|
| `id` | record id |
| `time` | timestamp |
| `type` | event type |
| `source` | sender class |
| `subject` | target as `<name>/<id>`: the entity name (`EntityUtils.getEntityName`, uppercase, ex. `RUN/<id>`) for entity targets, the fully qualified class name otherwise |
| `data`, `datacontenttype` | payload as canonical JSON (JCS), `application/json` |
| `traceparent` | trace (distributed tracing extension) |
| extensions | `actor`, `owner`, `authflow`, `project` (absent when null), `instance`, `kind` (entity events), `result`, `chainid`, `prevhash` |

Avro and Protobuf are official CloudEvents formats: they remain possible representations without a change of model.

## Integrity

The trail is **tamper-evident**: changes are detected, not prevented. Preventing them (append-only storage, insert-only grants, object lock) belongs to the storage and to whoever runs it.

**Hash chain.** The listener, the single consumer, chains records in delivery order:

```
hash = SHA256(prevhash ‖ CORE_DIGEST ‖ EXT_DIGEST)
```

`CORE_DIGEST` and `EXT_DIGEST` are computed as defined by the CloudEvents verifiability extension: per attribute, over canonical values, the same for every representation. Exactly:

- `CORE_DIGEST`: the nine attributes of the extension in its order (`id`, `source`, `specversion` = `1.0`, `type`, `datacontenttype` = `application/json`, `dataschema` absent, `subject`, `time` truncated to the second, `data`), `data` being the canonical bytes written (an empty payload is `{}`);
- `EXT_DIGEST`: a **fixed list, in this order**: `actor`, `owner`, `authflow`, `project`, `instance`, `kind`, `result`, `traceparent`, `chainid`. All are strings (UTF-8); an absent one (no project, no kind) hashes the empty input. `prevhash` enters the link directly, `dssematerial` signs the record and is not part of it. The list is not carried by the records: changing it is a change of format;
- the algorithm **as the extension writes it** is the reference: its published `CORE_DIGEST` examples (test vectors, walkthrough) can not be reproduced from it, and the walkthrough signature does not verify with its test key, while its `EXT_DIGEST` vectors and the signatures of its test cases do. Where the examples disagree with the text, the text wins;
- in the link, `prevhash` enters as its raw 32 bytes (Base64 is only how the attribute is written). Records carry `chainid` and `prevhash` (Base64, as the digests of the extension); verifiers recompute `hash`. Every process start opens a new chain: `chainid` is a UUIDv7, so chains sort by start, and the first record of a chain has a zero `prevhash` (32 zero bytes). There is no genesis record. Chains of different starts are not linked: deleting the whole chain of one run of core is not detected by the chain, only by the gap in the start times.

A changed, removed, inserted or reordered record breaks the chain. The chain orders delivery, not the events: it claims nothing about concurrent events.

**Checkpoints.** At a fixed distance (`checkpoint-every` records or `checkpoint-interval`, whichever comes first), the listener emits an `audit.checkpoint` record, chained like any other, its `prevhash` being the current head, signed as defined by the verifiability extension (`dssematerial`, a DSSE envelope with its `keyid`) with the verification material exactly as the extension defines it (`core`, `ext` over `signedextattrs: ["chainid", "prevhash", "instance"]`, DSSE `payloadType` `https://cloudevents.io/verifiability/dsse/v0.1`), so the signature covers the head and binds the chain to the installation; any verifier of the extension checks it without knowing the chain. Its target is the chain (`AuditRecord`, id `chainid`), its payload `{ "records": <event records in the chain so far, checkpoints excluded>, "since": <event records since the previous checkpoint>, "closing": <true only for the last checkpoint of a graceful shutdown> }`; its envelope is the listener's (initiator `system`, flow `internal`, no project, a fresh trace). A last checkpoint closes the chain at a graceful shutdown, after the channel is drained and before the sink's `flush()`: a cleanly stopped chain verifies to its last record. The key is the audit's own, never the token signing key: a JWK set provided by the admin (`audit.integrity.keystore.path`), the key chosen by `kid` (`audit.integrity.keystore.kid`, otherwise the first signing key of the set), as for the token keystore. The algorithm follows the key: EdDSA for Ed25519, ECDSA with SHA-256/384/512 by curve (signature as raw `r‖s`), RSA PKCS#1 v1.5 with SHA-256. With no keystore, checkpoints are written **unsigned** and a warning is logged at startup: the chain still detects changes that do not recompute it, and checkpoints still close segments. Core never generates a key: a key made at startup is lost at restart and proves nothing that an unsigned checkpoint does not. Verifiers need only the public key. Only checkpoints are signed: a signature per record is slow and large.

What it proves: the integrity of what reached the sink. A record lost after the listener leaves a gap the verification finds. A record dropped before the listener (full channel) never entered the chain and is known only from the logs. Cutting the end of the chain is detected down to the last checkpoint.

**Truncation is detected by cadence, proven only elsewhere.** Nothing inside the trail can prove that its end is the real end: cutting everything after any checkpoint, that one included, leaves a chain that verifies, and a separate checkpoint file next to the trail would be cut just as easily. So checkpoints keep a **cadence**: one is emitted every `checkpoint-interval` even when no record arrived (an idle checkpoint, `since` = 0), and a graceful shutdown ends the chain with a `closing` checkpoint. The verifier's rule: while core runs, two checkpoints are never more than `checkpoint-interval` + `checkpoint-grace` apart, and a chain that ended cleanly ends on a closing checkpoint. A chain that stops without one, followed by a longer gap before the next chain starts, is a crash or a truncation (the core logs tell them apart); a live chain whose last checkpoint is older than the rule allows is truncated, or core is stuck. Core schedules checkpoints on the monotonic clock (wall clock jumps never shift the cadence) and logs a warning, with the delay, for a checkpoint emitted later than the rule allows (ex. a stalled sink), so that operators can tell a slow sink from tampering. The grace covers pauses and fsync spikes; a sink that can stall for longer needs a larger one. Proof against truncation needs the heads kept outside the reach of whoever can write the trail (a collector, a timestamp authority, a transparency log): not provided by core.

The verifiability extension truncates `time` to the second: the full timestamp is stored, but sub-second time is not covered by the digest.

## Personal data

The trail must survive erasure requests (GDPR) while staying verifiable. Erasing data from a chained record would break the chain. So **no personal data enters the chain**:

- actor and owner, and the id of a target that is a user, are **opaque user ids** from the core user record, never usernames;
- payloads and results carry ids only (see "Rules for producers"), with the names users give to objects and files (entity names, file paths): they are what a trail must show, and are accepted as such.

The one exception is chosen by the admin: entity content in `full` form (see "Entity events") puts the objects, with their personal data, into the chain, and erasure can no longer reach them. The default (`digest`) keeps the rule.

Erasure removes or anonymizes the user record: the mapping from opaque id to person is gone, the trail becomes anonymous for that person, and no record is touched. While the mapping exists the trail is pseudonymous, which is still personal data: who may resolve ids is an authorization matter of core.

The core identity (`UserAuthentication`) carries the id of the user record (`getId()`); its name stays the username, so `createdBy`, `updatedBy` and metadata keep the username. Only a login writes the user record: at the first login the identity gets a new id, stored with the record. Identities built for work on behalf of a user (`build`, owner context) never write: a user with no record yet carries a fresh id, not stored, until the next login. Such an identity gets a different id at every build, so the records of work done on behalf of a user who has not logged in since the upgrade (or whose record was deleted) are not linkable to each other, nor to the user, until the user logs in again. Accepted: users log in again.

The opaque user id: 128 bits from `SecureRandom`, Crockford base32 lowercase (26 characters).

- **Random**, never derived from the username or the upstream subject: a derived id can be computed again from its input, and erasing the mapping would anonymize nothing.
- **Not time ordered**: a creation time in the id leaks when the user first logged in and narrows who is who.
- **No prefix**: the kind of an id travels next to it (the target type, the field name), never inside it. A prefix tells anyone who sees the id what kind of principal it is.

## Retention

**Core never deletes audit records.** Retention, its minimum (the AI Act requires keeping logs of high-risk systems at least six months) and its maximum (GDPR storage limitation), is a job run outside core by whoever operates the deployment.

Core provides the layout that makes deletion safe:

- the trail is deleted only in **whole segments, from the oldest**: segments end on checkpoints, so what remains verifies from the oldest checkpoint present;
- file sink: one file is one segment, deleting the oldest files is enough;
- jdbc sink: rows carry `chainid`, segments are bounded by `audit.checkpoint` records.

## Configuration

```yaml
audit:
  enabled: true                      # AUDIT_ENABLED
  queue:
    capacity: 10000                  # AUDIT_QUEUE_CAPACITY
    offer-timeout: 50ms              # AUDIT_QUEUE_OFFER_TIMEOUT: then the record is dropped
    drain-timeout: 10s               # AUDIT_QUEUE_DRAIN_TIMEOUT: still accepting at shutdown, then the rest is dropped
    max-payload-size: 1MB            # AUDIT_MAX_PAYLOAD_SIZE: larger canonical payloads are rejected
  entity:
    content: digest                  # AUDIT_ENTITY_CONTENT: digest | full (see "Entity events")
  integrity:                         # all set by the admin
    checkpoint-every: 1000           # AUDIT_CHECKPOINT_EVERY: records
    checkpoint-interval: 60s         # AUDIT_CHECKPOINT_INTERVAL: also when idle
    checkpoint-grace: 5s             # AUDIT_CHECKPOINT_GRACE: cadence tolerance, late warning
    keystore: { path: , kid: }       # AUDIT_KEYSTORE_PATH, AUDIT_KEYSTORE_KID: none = unsigned
  sink:
    type: file                       # AUDIT_SINK_TYPE: file | jdbc | s3
    file: { path: ./data/audit, rotate-size: 100 }   # AUDIT_FILE_PATH, AUDIT_FILE_ROTATE_SIZE (MB)
    jdbc: { url: , username: , password: , table: audit_records }   # AUDIT_JDBC_URL, AUDIT_JDBC_USERNAME, AUDIT_JDBC_PASSWORD, AUDIT_JDBC_TABLE
    s3: { bucket: , prefix: audit/, endpoint: , region: us-east-1, path-style: false, access-key: , secret-key: }   # AUDIT_S3_*
```

## Events recorded

| source | types |
|---|---|
| entity services and the secret service (create, update, delete) | `entity.create`, `entity.update`, `entity.delete` |
| lifecycle (actions, callbacks) | `entity.perform`, `entity.handle` |
| credentials (token responses, runs) | `credentials.issue` |
| tokens (access, refresh, personal access) | `token.issue`, `token.revoke` |
| users | `user.login`, `user.create`, `user.delete` |
| secret values | `secret.read`, `secret.write` |
| files (links issued, folders removed) | `files.download_url`, `files.upload_url`, `files.upload_start`, `files.upload_complete`, `files.delete` |
| integrity | `audit.checkpoint` |

Not recorded: status writes for progress and metrics, observations that leave the state as it is (a monitor poll of a running run), repository events (`EntityEvent`), runtime callbacks, single parts of multipart uploads.

### Entity events

Published by `BaseEntityServiceImpl` and `BaseLifecycleManager` (`entity-base`) through the entity publisher of their type (`EntityAuditPublisher<D>`, one per injection point, built by `component-audit` for the injected type; with audit disabled it records nothing). The sender is the base class that publishes: the target names the entity type.

| type | published by | when |
|---|---|---|
| `entity.create` | `create` | once the object is stored and, when a state was asked, after the walk to it: `ok` with the state the object has, also when the walk failed (the object exists; the caller gets the error). A create that fails before storing has nothing to target and is not recorded |
| `entity.update` | `update` | every call, internal callers included (runtimes setting a built image, container images): sender and initiator tell them apart. A state change asked by the update is part of it |
| `entity.delete` | `delete` | every object deleted, one each: bulk deletes (`deleteBy*`), cascades through the operations bus and finalizers all reach `delete(id)`, and share the trace of the request that started them |
| `entity.perform` | `perform(dto, event, input)` | the entry point of actions (users, agents), once per call. The internal `perform` with a caller effect (the `DELETE` of a delete) is not recorded |
| `entity.handle` | `handle(dto, state, input, traverse)` | the entry point of callbacks (observed states, ex. runnables), once per call **when the state changes**: an observation that leaves the state as it is (a monitor poll of a running run, a repeated observation, accepted or rejected) is not an event and is not recorded. The internal `handle` used by create, update and delete, and `DetachedRecovery`, are not recorded |

`result`: `ok`; on failure the exception class only, never its message (messages carry names and values): `rejected: <class>` for caller errors (`IllegalArgumentException`, `BindException`, `DuplicatedEntityException`, `NoSuchEntityException`, `InvalidTransitionException`), `error: <class>` otherwise.

Payloads:

| type | payload |
|---|---|
| `entity.create` | `name`, `state`, content |
| `entity.update` | `name`, `state`, content (with `digests` as `{ before, after }`); a failed update carries `name` and `state` only |
| `entity.delete` | `name`, `state` (`DELETING` while the lifecycle finalizes, `DELETED` when gone) |
| `entity.perform` | `action`, `logical`; for a logical action that produced an object, `output: { type, id }` (a reference) |
| `entity.handle` | `from`, `to` (the state reached; the requested one when rejected) |

**Content** of create and update, chosen by the admin (`audit.entity.content`):

- `digest` (default): `content: "digest"`, `digests: { metadata, spec, status }`, each the SHA-256 (Base64) of the CBOR encoding of the map with keys sorted (an absent map as `{}`). The trail proves which content an object had, when and by whom; the content itself is read from the store (versions, backups), and a store that was changed no longer matches.
- `full`: `content: "full"`, `entity`: the object as stored, CBOR, Base64. Numbers of any kind are safe inside it, and the chain hashes a string. The previous content is the `entity` of the previous record. **Personal data enters the chain**: free text of the user (descriptions, labels, parameters, code) and the username of the creator (`user`) can never be erased without breaking it. The admin chooses it knowingly.

A `full` payload past `max-payload-size` is recorded as `digest`, with a warning: the record is never lost for its size.

### Secret events

`SecretServiceImpl` (`entity-secret`) is not an entity service, and publishes through the entity publisher of `Secret` itself:

- create, update and delete as `entity.create`, `entity.update`, `entity.delete`, with the rules, results and payloads of the entity events (content by `audit.entity.content`). Metadata and spec of a secret hold its path and provider, never its value. Deleting the secrets of a project deletes them one by one: one `entity.delete` each;
- reads and writes of the values as `secret.read` and `secret.write`, one per secret, in `getSecretData(id)` and `storeSecretData(id, value)`: the calls for a project with a list of names go through them, so a run reading three secrets records three `secret.read`, in the trace of the action that builds the run. The initiator is the actor of that action, or its owner for asynchronous work.

`secret.read` and `secret.write` target the secret, with payload `{ name, provider }` (the provider of the spec): never the value, its length or a hash of it (a short value is found again from its hash). **Only successful reads and writes are recorded**: authorization happens before the service, so what fails inside it (provider missing or failing, invalid names) is operational and logged, and a failed read handed nothing out. Names that match no secret are not recorded.

### File events

Core records the **links it issues** and the folders it removes. Presigned links are signed inside core with the credentials of the user (not a `credentials.issue`: they never leave core); the link is the grant, so the event records what was granted (path, expiry), never the link. Clients writing to the store with their own keys ask core for nothing and leave no `files.*` event: their uploads show as the `entity.perform` (upload) and the transition to `READY` of the object.

Published by `BaseFilesService` (`component-files`), for every entity type and for extensions, whatever the caller:

| type | method | when |
|---|---|---|
| `files.download_url` | `downloadFileAsUrl` (object, or a path in it) | a link issued |
| `files.upload_url` | `uploadFileAsUrl` | a link issued: a call without a file name returns the folder only, not recorded |
| `files.upload_start` | `startMultiPartUpload` | a multipart upload started |
| `files.upload_complete` | `completeMultiPartUpload` | a multipart upload completed by core |
| `files.delete` | `BaseFilesFinalizer`, `ProjectChildrenFinalizer` | a folder actually removed: the own folder of a deleted object, the project base. Files kept (not owned, still referenced, outside the layout, malformed base) are not recorded. In the trace of the `entity.delete` |

Not recorded: single parts of multipart uploads, files info (read or stored: a status write of the client).

**Target.** A stored object is the target, through its entity publisher (kind, project in the envelope); `files.delete` of the project base targets the project. An upload before the object exists (pre-create) targets the object to be, `(type, id)`, through the generic publisher, with `project` and `name` in the payload (no envelope project: a known limit). Without an id from the client the folder gets a random id, and that id is the target; a multipart complete without an id targets its `upload_id`, which links it to its start. The random ids may never match an object (the client can create it with another id): a limit of the pre-create flow, to be fixed with it, not by the trail. Uploads of an extension through its parent target the parent, owner of the folder, with the extension name as `name`.

**Payload**: `path` granted (the store path of the info, or the folder removed), `expires_in` (seconds, when the link expires), `upload_id` (multipart). Never the link. Paths are recorded **without credentials** (`PathUtils.withoutCredentials`): user info (`user:password@`) is removed, and for web urls (http, https, ftp, which the http store returns as links themselves) query and fragment (signatures, tokens); object store keys are kept whole.

**Failures**: refusals of the service are recorded as `rejected: <class>`, with the path asked: uploads outside `UPLOADING`, paths outside the allowed folder, invalid paths. Objects not found (nothing to target), store errors and stores returning nothing (nothing granted) are logged, not recorded. Removals are recorded only when done: a store error fails the finalizer, and the delete stays `DELETING`.

### Identity events

Users, tokens and credentials. The target is always the **user record** (`User`, by opaque id), and the event is published **under the identity of that user**: the initiator is the user who logged in, received the token or the credentials. When the current identity is already that user it is kept as is (a delegated actor stays); otherwise (ex. a token endpoint authenticated by the client) the user's identity is set only while publishing, then the previous one is restored. The one exception is `token.revoke`, published under the identity asking: the owner, or whoever revoked a token of another user, the owner staying the target. `UserAuthenticationHelper` builds the event and switches the identity around the producer's own `publish` call, so the source of the record is the producer. No project: credentials are for a user. Authentication failures are not recorded yet.

| type | published by | when |
|---|---|---|
| `user.login` | `AuthorizationEndpoint` (upstream OIDC login), `PasswordGranter` | interactive logins only: token exchange, refresh, client credentials and personal access tokens are not logins |
| `user.create` | `UserAuthenticationManagerImpl` | the first login, when the user record is created |
| `user.delete` | `MyUserManager.deleteMyUser` | a user deleting themselves; `error: <class>` when a finalizer failed |
| `token.issue` | `JwtTokenService` | every token generated, one event each: an access token and its refresh token are two events. Published where tokens are made, so any caller is recorded, grant or not |
| `token.revoke` | `JwtTokenService` | a refresh or personal access token actually removed: revocation by its owner or by another identity (the initiator), and every token removed by the user delete (same trace as `user.delete`). A refresh token consumed by a refresh grant is not revoked: the `subject_token` of the tokens issued records it |
| `credentials.issue` | `CredentialsServiceImpl`, `RunLifecycleManager.dispatch` | credentials returned with a token response, or attached to a runnable (`SecuredRunnable`) dispatched for a run |

Payloads use the OAuth names ([RFC 6749](https://www.rfc-editor.org/rfc/rfc6749), [RFC 8693](https://www.rfc-editor.org/rfc/rfc8693), [RFC 7009](https://www.rfc-editor.org/rfc/rfc7009)):

| type | payload |
|---|---|
| `token.issue` | `grant_type` (when known: `authorization_code`, `password`, `client_credentials`, `refresh_token`, `urn:ietf:params:oauth:grant-type:token-exchange`, `pat`), `issued_token_type` (`access_token`, `refresh_token`, `pat`), `id` (jti of the access token, id of the refresh or personal access token), `audience` (list: core's audience for access and personal access tokens, the issuer for refresh tokens), `scope` (space separated), `expires_in` (seconds), `subject_token` (the id of the refresh token presented, in a refresh grant) |
| `token.revoke` | `token_type_hint` (`refresh_token`, `pat`), `id` |
| `credentials.issue` | `credentials`: the simple class names of the credentials, never their values or provider. A provider can publish its own events |
| `user.*` | empty |

Exchange is a grant (`token.issue` with `grant_type` token exchange), not an event of its own. Credentials are not part of `token.issue`: the scope of the token shows that they were asked, `credentials.issue` in the same trace shows which. If credentials become scoped per project, `credentials.issue` will carry the project in its payload.

## Looking ahead

- MCP tool calls (`mcp.tool`), related to the operations they cause by trace.
- Authentication failures, with a decision on throttling.
- Metrics of the pipeline (dropped records, sink failures), with the monitoring of core.
- A verification tool.
- Further sinks (MQTT) and representations (Avro, Protobuf), external anchoring of checkpoints.
