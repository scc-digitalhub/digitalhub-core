/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtime.tvm;

import com.fasterxml.jackson.databind.JsonNode;
import it.smartcommunitylabdhub.commons.accessors.fields.KeyAccessor;
import it.smartcommunitylabdhub.commons.accessors.spec.RunSpecAccessor;
import it.smartcommunitylabdhub.commons.accessors.spec.TaskSpecAccessor;
import it.smartcommunitylabdhub.commons.annotations.common.EffectType;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.infrastructure.Effect;
import it.smartcommunitylabdhub.commons.jackson.JacksonMapper;
import it.smartcommunitylabdhub.commons.models.metadata.BaseMetadata;
import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.functions.FunctionManager;
import it.smartcommunitylabdhub.models.Model;
import it.smartcommunitylabdhub.models.ModelManager;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.RunManager;
import it.smartcommunitylabdhub.runtime.tvm.config.TvmProperties;
import it.smartcommunitylabdhub.runtime.tvm.runners.TvmRunnerHelper;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmCompileRunSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmTargetValidator;
import it.smartcommunitylabdhub.runtime.tvm.specs.serve.TvmServeRunSpec;
import jakarta.annotation.Nullable;
import java.io.Serializable;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.validation.BindException;

@Component
@EffectType(stages = "onDeleting", type = Run.class, kinds = TvmCompileRunSpec.KIND)
@RequiredArgsConstructor
class TvmModelReferences implements Effect<Run> {

    private static final String COMPILED_MODELS = "compiled_models";

    private final FunctionManager functions;
    private final ModelManager models;
    private final ObjectProvider<RunManager> runs;
    private final TvmProperties properties;

    void recordBuild(Run run) {
        Model model = output(run, "ir_module", "tvm-ir");
        Function function = function(run);
        if (!model.getKey().equals(function.getSpec().get("ir_model"))) {
            patch(function, Map.of("ir_model", model.getKey()), null);
        }
    }

    void recordCompile(Run run) {
        Model model = output(run, "compiled_so", "tvm-so");
        var entry = new HashMap<String, Serializable>();
        entry.put("compiled_so", model.getKey());
        entry.put("ir_model", inputIr(run));
        String target = TvmRunnerHelper.modelTarget(model);
        entry.put("target", target != null && target.stripLeading().startsWith("{")
            ? JacksonMapper.OBJECT_MAPPER.convertValue(TvmTargetValidator.parse(target), JacksonMapper.typeRef)
            : target);
        entry.put("requested_at", BaseMetadata.from(run.getMetadata()).getCreated().toInstant().toEpochMilli());
        patchCompilation(function(run), run.getId(), entry);
    }

    @Override
    public void process(String stage, Run run, @Nullable Serializable output) {
        removeCompilation(run, null);
    }

    void removeCompilation(Run run, @Nullable String modelKey) {
        Function function = findFunction(run);
        if (function == null || !(function.getStatus().get(COMPILED_MODELS) instanceof Map<?, ?> entries)) return;
        if (!entries.containsKey(run.getId())) return;
        if (modelKey != null) {
            if (!(entries.get(run.getId()) instanceof Map<?, ?> entry)) return;
            if (!modelKey.equals(entry.get("compiled_so"))) return;
        }

        try {
            patchCompilation(function, run.getId(), null);
        } catch (NoSuchEntityException ignored) {
            // Project deletion can remove the Function between lookup and update.
        }
    }

    private void patchCompilation(Function function, String runId, @Nullable Serializable entry) {
        // JSON Merge Patch removes only this Run's key when the entry is null.
        var byRun = new HashMap<String, Serializable>();
        byRun.put(runId, entry);
        patch(function, null, Map.of(COMPILED_MODELS, byRun));
    }

    private static Serializable inputIr(Run run) {
        // Older runs can carry the Function's IR snapshot instead of an explicit input.
        return run.getSpec().getOrDefault("ir_model_path", run.getSpec().get("ir_model"));
    }

    private Model output(Run run, String field, String kind) {
        if (run.getStatus().get("outputs") instanceof Map<?, ?> outputs && outputs.get(field) instanceof String key) {
            var ref = KeyAccessor.with(key);
            if ("model".equals(ref.getType()) && kind.equals(ref.getKind()) && run.getProject().equals(ref.getProject())
                    && ref.getId() != null) {
                Model model = TvmRunnerHelper.resolveModel(key, models);
                if (key.equals(model.getKey()) && "READY".equals(model.getStatus().get("state"))) {
                    return model;
                }
            }
        }
        throw new CoreRuntimeException("TVM Run " + run.getId() + " requires a READY " + kind + " in status.outputs." + field);
    }

    private Function function(Run run) {
        Function function = findFunction(run);
        if (function == null) {
            throw new CoreRuntimeException("TVM Run " + run.getId() + " requires a matching versioned Function");
        }
        return function;
    }

    @Nullable
    private Function findFunction(Run run) {
        var ref = RunSpecAccessor.with(run.getSpec());
        if (!StringUtils.hasText(ref.getFunctionId())) return null;
        try {
            Function function = functions.find(ref.getFunctionId());
            return function != null && matchesFunction(function, run) ? function : null;
        } catch (StoreException e) {
            throw new CoreRuntimeException("Could not read Function " + ref.getFunctionId(), e);
        }
    }

    private static boolean matchesFunction(Function function, Run run) {
        if (!TvmRuntime.RUNTIME.equals(function.getKind()) || !function.getProject().equals(run.getProject())) return false;
        String key = TaskSpecAccessor.build(function.getKind(), function.getProject(), function.getName(), function.getId());
        return key.equals(run.getSpec().get("function"));
    }

    private void patch(Function function, Map<String, Serializable> spec, Map<String, Serializable> status) {
        // A merge updates only our keys under CORE's per-Function lock. The service can modify its DTO.
        for (int attempt = 1; ; attempt++) {
            Function change = Function.builder()
                .id(function.getId()).kind(function.getKind()).project(function.getProject()).name(function.getName())
                .user(function.getUser()).spec(spec).status(status).build();
            try {
                functions.update(function.getId(), change, spec != null, true);
                return;
            } catch (BindException e) {
                throw new CoreRuntimeException("Invalid model reference for " + function.getKey(), e);
            } catch (StoreException e) {
                if (attempt == 3) throw new CoreRuntimeException("Could not update " + function.getKey(), e);
            }
        }
    }

    void pinServeModel(Run run) {
        TvmServeRunSpec spec = TvmServeRunSpec.with(run.getSpec());
        if (spec.getSoModelPath() != null) return;

        String preset = spec.getTargetArchitecture();
        if (!StringUtils.hasText(preset)) {
            throw new IllegalArgumentException("Select a profile with a TVM serving target, set target_architecture, or provide so_model_path");
        }
        JsonNode target = TvmTargetValidator.servingTarget(properties.target(preset).target());
        if (target == null) {
            throw new IllegalArgumentException("Serving target " + preset + " needs a concrete host architecture; set so_model_path or select a concrete preset");
        }
        Function function = function(run);
        Object ir = function.getSpec().get("ir_model");
        if (!(ir instanceof String irKey) || !StringUtils.hasText(irKey)) {
            throw new IllegalArgumentException("No IR for " + function.getKey() + "; run tvm+build or set so_model_path");
        }

        // Validate candidates in request order. Callback replay and completion order do not change the choice.
        Object index = function.getStatus().get(COMPILED_MODELS);
        if (index instanceof Map<?, ?> entries) {
            var candidates = entries.entrySet().stream()
                .map(e -> new Compilation(e.getKey().toString(), JacksonMapper.OBJECT_MAPPER.valueToTree(e.getValue())))
                .filter(c -> irKey.equals(c.entry().path("ir_model").textValue()) && c.entry().path("requested_at").canConvertToLong())
                .sorted(Comparator.comparingLong(Compilation::requestedAt).thenComparing(Compilation::runId).reversed())
                .toList();
            for (var candidate : candidates) {
                JsonNode saved = candidate.entry().path("target");
                String key = candidate.entry().path("compiled_so").textValue();
                if (key != null && key.matches(TvmServeRunSpec.COMPILED_PATH_REGEX) && matchesTarget(target, saved.isTextual() ? saved.textValue() : saved.toString())
                        && available(function, candidate.runId(), key, target)) {
                    run.setSpec(MapUtils.mergeMultipleMaps(run.getSpec(), Map.of("so_model_path", key)));
                    return;
                }
            }
        }
        throw new IllegalArgumentException("No completed compilation for IR " + irKey + " and serving target " + preset
            + "; run tvm+compile for that target or set so_model_path");
    }

    @Nullable
    Run findProducer(String project, String runId, String modelKey) {
        try {
            Run run = runs.getObject().find(runId);
            if (run == null || !TvmCompileRunSpec.KIND.equals(run.getKind()) || !project.equals(run.getProject())) return null;
            if (!(run.getStatus().get("outputs") instanceof Map<?, ?> outputs)) return null;
            return modelKey.equals(outputs.get("compiled_so")) ? run : null;
        } catch (StoreException e) {
            throw new CoreRuntimeException("Could not read Compile Run " + runId, e);
        }
    }

    private boolean available(Function function, String runId, String key, JsonNode target) {
        Run producer = findProducer(function.getProject(), runId, key);
        if (producer == null || !"COMPLETED".equals(producer.getStatus().get("state"))
                || !matchesFunction(function, producer)
                || !Objects.equals(function.getSpec().get("ir_model"), inputIr(producer))) {
            return false;
        }
        try {
            Model model = models.find(KeyAccessor.with(key).getId());
            return model != null && key.equals(model.getKey()) && "READY".equals(model.getStatus().get("state"))
                && matchesTarget(target, TvmRunnerHelper.modelTarget(model));
        } catch (StoreException e) {
            throw new CoreRuntimeException("Could not look up compiled model " + key, e);
        }
    }

    private static boolean matchesTarget(JsonNode target, String stored) {
        try {
            return target.equals(TvmTargetValidator.servingTarget(stored));
        } catch (IllegalArgumentException e) {
            // An invalid historical target cannot satisfy this request.
            return false;
        }
    }

    private record Compilation(String runId, JsonNode entry) {
        long requestedAt() {
            return entry.path("requested_at").longValue();
        }
    }
}
