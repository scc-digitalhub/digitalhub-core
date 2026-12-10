# Entity metrics

Metrics logged on runs and models (ex. training loss, accuracy). Resource metrics (CPU, memory of runs) are a
separate concept (`ResourceMetrics`) and are not covered here.

## Model

A metric is a **series** identified by entity type, entity id and **name**. Names are free text: group related
series by naming (`loss/train`, `loss/validate`) and filter them back by prefix (`loss/*`). Series have no labels.

A series is a list of **points**:

```json
{ "_time": 1765370000000, "step": 100, "value": 0.93 }
```

- `_time`: epoch milliseconds; set by the server when missing.
- `step`: optional, free (ex. batch or epoch), in any order and with gaps.
- `value`: a number (double).

## Values on the API

A series value (`NumberOrNumberArray`) is one of four forms:

| Form       | Example                                       |
| ---------- | --------------------------------------------- |
| `number`   | `0.93`                                        |
| `number[]` | `[0.5, 0.4, 0.3]`                             |
| `point`    | `{"step": 100, "value": 0.93}`                |
| `point[]`  | `[{"step": 0, "value": 0.1}, {"step": 100, "value": 0.5}]` |

On write, **bare** values (`number`, `number[]`) become points with the same time (the write time) and steps
`0..n-1`; appended bare values continue the steps of the series. Points keep their fields.

On read, a series is **compacted** back to the bare forms when all its points share the same time and their steps
are `0..n-1` in order: one point is a `number`, more points a `number[]`. Any other series is returned as `point`
(one point) or `point[]`. Clients writing bare values read back exactly what they wrote; points written by newer
clients (explicit times or steps) are returned as points.

Points are ordered by time, then step (points without a step last).

## Endpoints

Per entity, under `/api/v1/-/{project}/{runs|models}/{id}`:

| Method   | Path              | Body                            | Effect                                       |
| -------- | ----------------- | ------------------------------- | -------------------------------------------- |
| `GET`    | `/metrics`        |                                 | all metrics, by name                         |
| `PUT`    | `/metrics`        | `{name: value}`                 | replace the given series                     |
| `POST`   | `/metrics`        | `{name: value}`                 | append to the given series                   |
| `DELETE` | `/metrics`        |                                 | delete all series                            |
| `GET`    | `/metrics/{name}` |                                 | one series                                   |
| `PUT`    | `/metrics/{name}` | value                           | replace the series                           |
| `POST`   | `/metrics/{name}` | value                           | append to the series                         |
| `DELETE` | `/metrics/{name}` |                                 | delete the series                            |

Series are created on the first write. `{name}` is the rest of the path, so names may contain slashes:
`/metrics/loss/train` is the metric `loss/train` (send plain slashes: encoded ones, `%2F`, are rejected by the
server).

`GET` without query parameters returns the stored series **merged with the metrics embedded in the entity status**
(`status.metrics`, the status wins). With any of these filters it returns only the stored series matching them:

- `name` (repeatable, `/metrics` only): exact name, or prefix with a trailing `*` (`*` for all)
- `from`, `to`: time range in epoch millis, inclusive
- `stepFrom`, `stepTo`: step range, inclusive (points without a step are excluded)
- `limit`: maximum points per series, in order

Writes are limited to `metrics.max-points` points per request (`METRICS_MAX_POINTS`, default 100000). Invalid
values (arrays mixing numbers and points, points without a value or with unknown fields) are rejected with 400.

## Storage

`MetricsStore` is the storage contract; `JdbcMetricsStore` is the portable implementation (H2, PostgreSQL):

- `metric_series`: one row per series (`id`, `project`, `entity_name`, `entity_id`, `name`, `created`, `updated`),
  unique on (`entity_name`, `entity_id`, `name`).
- `metric_points`: one row per point (`series_id`, `ts`, `step`, `val`).

Appends are inserts; a replace deletes the points of the series and inserts the new ones. Each write runs in its
own transaction when a transaction manager is available, no guarantee is required. Operations a store does not
support fail with an error (400), there is no capability discovery.

Deleting an entity deletes its metrics (`BaseEntityMetricsFinalizer`).

## Migration (16.1.2)

`V16_1_2__metrics.sql` creates the tables. On PostgreSQL it also moves the content of the old `metrics` table
(one CBOR blob per series): each row becomes a series with the same id, and its values become points with steps
`0..n-1` and the migration time, so they read back as before. Rows whose entity no longer exists or whose content
can not be decoded are skipped with a `NOTICE`; the old table is kept for manual recovery and will be dropped in a
later version. On H2 (development) only the schema is migrated.

## Planned

- project level API (`/-/{project}/metrics`)
- aggregations (`agg`, summaries as a `point` per name)
- TimescaleDB store
