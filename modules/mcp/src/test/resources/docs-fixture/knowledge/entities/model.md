---
type: entity
title: Model Entity
description: Models, versioned trained models.
tags: [reference, model]
sources:
  - id: model-schemas
    resource: https://example.org/model.json
    title: Model spec schemas
generated: { by: test, at: 2026-12-18T00:00:00Z }
---

A model is a trained model.[^model-schemas] See [Run Entity](run.md) and [the kinds](#kinds).

# Kinds

Served by the [vLLM runtime](../runtimes/vllmserve.md#gpu-or-cpu), files on [the hub](https://huggingface.co/), listed in [the console](/-/demo/models). Not a link: `[x](y.md)`.

## Kind `huggingface`

A model on the Hub.[^model-schemas]

```yaml
# not a heading
kind: huggingface
```

## Kind `huggingface`

<!-- BEGIN GENERATED: spec-reference -->
<!-- Do not edit -->
| Field | Type |
| :--- | :--- |
| `spec.path` | string |
<!-- END GENERATED: spec-reference -->

#### Deep heading

Text under a level 4 heading.

# 1. Deploying an LLM (`vllmserve-text`)

Upload <!-- inline comment -->the weights.

[^model-schemas]: Model spec schemas
