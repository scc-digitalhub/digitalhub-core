/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtime.tvm;

import it.smartcommunitylabdhub.commons.accessors.spec.RunSpecAccessor;
import it.smartcommunitylabdhub.commons.annotations.infrastructure.RuntimeComponent;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.models.specs.Spec;
import it.smartcommunitylabdhub.commons.services.SecretService;
import it.smartcommunitylabdhub.framework.k8s.base.K8sFunctionBaseRuntime;
import it.smartcommunitylabdhub.framework.k8s.base.K8sFunctionTaskBaseSpec;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnable;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.functions.FunctionManager;
import it.smartcommunitylabdhub.models.ModelManager;
import it.smartcommunitylabdhub.relationships.RelationshipDetail;
import it.smartcommunitylabdhub.relationships.RelationshipName;
import it.smartcommunitylabdhub.relationships.RelationshipsMetadata;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.tvm.config.TvmProperties;
import it.smartcommunitylabdhub.runtime.tvm.runners.build.TvmBuildRunner;
import it.smartcommunitylabdhub.runtime.tvm.runners.compile.TvmCompileRunner;
import it.smartcommunitylabdhub.runtime.tvm.runners.serve.TvmServeRunner;
import it.smartcommunitylabdhub.runtime.tvm.specs.TvmFunctionSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.TvmRunSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.build.TvmBuildRunSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.build.TvmBuildTaskSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmCompileOptions;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmCompileRunSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmCompileTaskSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.serve.TvmServeRunSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.serve.TvmServeTaskSpec;
import it.smartcommunitylabdhub.runtime.tvm.status.InferenceV2Service;
import it.smartcommunitylabdhub.runtime.tvm.status.TvmRunStatus;
import it.smartcommunitylabdhub.tasks.Task;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

@Slf4j
@RuntimeComponent(runtime = TvmRuntime.RUNTIME)
public class TvmRuntime
    extends K8sFunctionBaseRuntime<TvmFunctionSpec, TvmRunSpec, TvmRunStatus, K8sRunnable>
    implements InitializingBean
{

    public static final String RUNTIME = "tvm";
    public static final String[] KINDS = { TvmBuildRunSpec.KIND, TvmCompileRunSpec.KIND, TvmServeRunSpec.KIND };

    public static final int UID = 1000;
    public static final int GID = 1000;
    public static final String HOME_DIR = "/shared";

    private TvmBuildRunner buildRunner;
    private TvmCompileRunner compileRunner;
    private TvmServeRunner serveRunner;
    private final TvmProperties properties;

    @Autowired
    private SecretService secretService;

    @Autowired
    private TvmModelReferences modelReferences;

    @Autowired
    private FunctionManager functionService;

    @Autowired
    private ModelManager modelManager;

    public TvmRuntime(@Qualifier("tvmProperties") TvmProperties properties) {
        Assert.notNull(properties, "properties are required");
        this.properties = properties;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        this.buildRunner = new TvmBuildRunner(properties, k8sBuilderHelper, k8sLabelHelper, modelManager);
        this.compileRunner = new TvmCompileRunner(properties, k8sBuilderHelper, k8sLabelHelper, modelManager);
        this.serveRunner = new TvmServeRunner(
            properties,
            k8sBuilderHelper,
            k8sLabelHelper,
            modelManager,
            functionService
        );
    }

    @Override
    public TvmRunSpec build(@NotNull Function function, @NotNull Task task, @NotNull Run run) {
        if (!isSupported(run)) {
            throw new IllegalArgumentException("Run kind " + run.getKind() + " unsupported");
        }

        TvmFunctionSpec funSpec = TvmFunctionSpec.with(function.getSpec());
        TvmRunSpec runSpec = switch (run.getKind()) {
            case TvmBuildRunSpec.KIND -> TvmBuildRunSpec.with(run.getSpec());
            case TvmCompileRunSpec.KIND -> TvmCompileRunSpec.with(run.getSpec());
            case TvmServeRunSpec.KIND -> TvmServeRunSpec.with(run.getSpec());
            default -> throw new IllegalArgumentException("Unknown run kind: " + run.getKind());
        };

        Map<String, Serializable> taskMap = switch (task.getKind()) {
            case TvmBuildTaskSpec.KIND -> TvmBuildTaskSpec.with(task.getSpec()).toMap();
            case TvmCompileTaskSpec.KIND -> TvmCompileTaskSpec.with(task.getSpec()).toMap();
            case TvmServeTaskSpec.KIND -> TvmServeTaskSpec.with(task.getSpec()).toMap();
            default -> throw new IllegalArgumentException("Unknown task kind: " + task.getKind());
        };

        // The task supplies common settings; TVM options belong to the run.
        boolean compile = runSpec instanceof TvmCompileRunSpec;
        Map<String, Serializable> map = new LinkedHashMap<>(runSpec.toMap());
        if (compile) {
            map = TvmCompileOptions.flatten(map);
        }
        taskMap.forEach(map::putIfAbsent);
        map.putAll(funSpec.toMap());

        if (compile) {
            map.putIfAbsent("tuning_mode", "off");
        }

        runSpec.configure(map);
        return runSpec;
    }

    @Override
    public Spec onBuilt(@NotNull Run run) {
        TvmRunSpec runSpec = new TvmRunSpec(run.getSpec());
        if (runSpec.getInputs() != null && !runSpec.getInputs().isEmpty()) {
            RelationshipsMetadata lineage = RelationshipsMetadata.from(run.getMetadata());
            List<RelationshipDetail> rels =
                lineage.getRelationships() != null ? new ArrayList<>(lineage.getRelationships()) : new ArrayList<>();

            runSpec
                .getInputs()
                .forEach((name, input) -> {
                    if (
                        rels
                            .stream()
                            .noneMatch(r -> r.getType() == RelationshipName.CONSUMES && r.getDest().equals(input))
                    ) {
                        RelationshipDetail dr = new RelationshipDetail(RelationshipName.CONSUMES, run.getKey(), input);
                        rels.add(dr);
                    }
                });

            lineage.setRelationships(rels);

            return lineage;
        }

        return null;
    }

    @Override
    public K8sRunnable run(@NotNull Run run) {
        if (!isSupported(run)) {
            throw new IllegalArgumentException("Run kind " + run.getKind() + " unsupported");
        }

        K8sFunctionTaskBaseSpec taskSpec = new K8sFunctionTaskBaseSpec();
        taskSpec.configure(run.getSpec());
        Map<String, String> secrets = secretService.getSecretData(run.getProject(), taskSpec.getSecrets());

        RunSpecAccessor runAccessor = RunSpecAccessor.with(run.getSpec());

        return switch (runAccessor.getTask()) {
            case TvmBuildTaskSpec.KIND -> buildRunner.produce(run, secrets);
            case TvmCompileTaskSpec.KIND -> compileRunner.produce(run, secrets);
            case TvmServeTaskSpec.KIND -> {
                modelReferences.pinServeModel(run);
                yield serveRunner.produce(run, secrets);
            }
            default -> throw new IllegalArgumentException("Unknown task kind in run spec: " + runAccessor.getTask());
        };
    }

    @Override
    public TvmRunStatus onRunning(@NotNull Run run, RunRunnable runnable) {
        TvmRunStatus status = TvmRunStatus.with(run.getStatus());
        if (runnable instanceof K8sRunnable k8sRunnable) {
            status.setState(k8sRunnable.getState());
            status.setMessage(k8sRunnable.getError());
        }
        if (!TvmServeRunSpec.KIND.equals(run.getKind()) || status.getService() == null) {
            return status;
        }

        String baseUrl = status.getService().getUrl();
        TvmServeRunSpec spec = TvmServeRunSpec.with(run.getSpec());
        String model = TvmServeRunner.resolveServedName(
            spec.getServedName(),
            RunSpecAccessor.with(run.getSpec()).getFunction()
        );
        if (!StringUtils.hasText(baseUrl) || !StringUtils.hasText(model)) {
            return status;
        }

        status.setInferenceV2(InferenceV2Service.from(baseUrl, model));
        return status;
    }

    @Override
    public TvmRunStatus onComplete(@NotNull Run run, RunRunnable runnable) {
        switch (run.getKind()) {
            case TvmBuildRunSpec.KIND -> modelReferences.recordBuild(run);
            case TvmCompileRunSpec.KIND -> modelReferences.recordCompile(run);
            default -> {}
        }
        return null;
    }

    @Override
    public boolean isSupported(@NotNull Run run) {
        return Arrays.asList(KINDS).contains(run.getKind());
    }
}
