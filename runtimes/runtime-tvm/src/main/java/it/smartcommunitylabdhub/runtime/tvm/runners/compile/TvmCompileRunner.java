/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtime.tvm.runners.compile;

import it.smartcommunitylabdhub.commons.Keys;
import it.smartcommunitylabdhub.commons.accessors.spec.TaskSpecAccessor;
import it.smartcommunitylabdhub.commons.jackson.JacksonMapper;
import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.framework.k8s.kubernetes.K8sBuilderHelper;
import it.smartcommunitylabdhub.framework.k8s.kubernetes.K8sLabelHelper;
import it.smartcommunitylabdhub.framework.k8s.model.ContextRef;
import it.smartcommunitylabdhub.framework.k8s.model.ContextSource;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreEnv;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sJobRunnable;
import it.smartcommunitylabdhub.models.Model;
import it.smartcommunitylabdhub.models.ModelManager;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.tvm.config.TvmProperties;
import it.smartcommunitylabdhub.runtime.tvm.runners.TvmBaseRunner;
import it.smartcommunitylabdhub.runtime.tvm.runners.TvmRunnerHelper;
import it.smartcommunitylabdhub.runtime.tvm.specs.TvmFunctionSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmCompileRunSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmCompileTaskSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmTargetValidator;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmTuningMode;
import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmTuningRunner;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.util.StringUtils;

public class TvmCompileRunner extends TvmBaseRunner {

    private static final String COMPILE_SCRIPT = "compile_model.py";

    private final ModelManager modelManager;

    public TvmCompileRunner(
        TvmProperties properties,
        K8sBuilderHelper k8sBuilderHelper,
        K8sLabelHelper k8sLabelHelper,
        ModelManager modelManager
    ) {
        super(properties, k8sBuilderHelper, k8sLabelHelper);
        this.modelManager = modelManager;
    }

    public K8sJobRunnable produce(Run run, Map<String, String> secretData) {
        TvmCompileRunSpec runSpec = TvmCompileRunSpec.with(run.getSpec());
        var optimization = runSpec.getOptimization();
        var tuning = runSpec.getTuning();
        TvmFunctionSpec functionSpec = runSpec.getFunctionSpec();
        TvmCompileTaskSpec taskSpec = runSpec.getTaskCompileSpec();
        String funcName = TaskSpecAccessor.with(run.getSpec()).getFunction();

        boolean explicitTarget = runSpec.getTarget() != null && !runSpec.getTarget().isEmpty();
        TvmProperties.Target profile = properties.target(runSpec.getTargetArchitecture());
        if (explicitTarget && profile != properties.target("auto")) {
            throw new IllegalArgumentException(
                "Use target or target_architecture, not both; leave the profile at auto"
            );
        }
        var targetDefinition = explicitTarget
            ? ("cuda".equals(runSpec.getTarget().get("kind"))
                ? JacksonMapper.OBJECT_MAPPER : JacksonMapper.CUSTOM_OBJECT_MAPPER).valueToTree(runSpec.getTarget())
            : TvmTargetValidator.parse(profile.target());
        TvmTargetValidator.validate(targetDefinition);
        boolean cuda = "cuda".equals(targetDefinition.path("kind").asText());
        if (cuda && tuning.getTuningMode() == TvmTuningMode.tune) {
            for (String limit : TvmTargetValidator.CUDA_TUNING_LIMITS) {
                if (!targetDefinition.has(limit)) {
                    throw new IllegalArgumentException("CUDA tuning requires target." + limit + " from the real device");
                }
            }
        }
        String target = explicitTarget || cuda ? targetDefinition.toString() : profile.target();

        String irModelKey = StringUtils.hasText(runSpec.getIrModelPath())
            ? runSpec.getIrModelPath()
            : (functionSpec != null ? functionSpec.getIrModel() : null);
        if (!StringUtils.hasText(irModelKey)) {
            throw new IllegalArgumentException(
                "tvm+compile needs an IR model: set run.ir_model_path or run tvm+build first " +
                    "(function.spec.ir_model is empty)"
            );
        }
        String irPath = irModelKey;
        if (irModelKey.startsWith(Keys.STORE_PREFIX)) {
            Model ir = TvmRunnerHelper.resolveModel(irModelKey, modelManager);
            irPath = TvmRunnerHelper.modelPath(ir, irModelKey);
            irModelKey = ir.getKey();
        }
        // Keep the exact input even if a newer Build completes while this Job runs.
        run.setSpec(MapUtils.mergeMultipleMaps(run.getSpec(), Map.of("ir_model_path", irModelKey)));
        String irFolder = TvmRunnerHelper.modelDir(irPath);

        Integer cpuCores = requestedCpuCores(taskSpec);
        Integer targetNumCores = optimization.getTargetNumCores() != null ? optimization.getTargetNumCores() : cpuCores;
        String crossCc = StringUtils.hasText(optimization.getCrossCc())
            ? optimization.getCrossCc()
            : (explicitTarget ? null : profile.linker().command());
        List<String> crossCcOptions =
            optimization.getCrossCcOptions() != null
                ? optimization.getCrossCcOptions()
                : (explicitTarget ? List.of() : profile.linker().options());
        validateTuning(runSpec, targetNumCores, cpuCores, cuda);

        List<CoreEnv> envs = createEnvList(run, taskSpec);
        envs.add(new CoreEnv("TVM_TASK_KIND", TvmCompileTaskSpec.KIND));
        envs.add(new CoreEnv("TVM_FUNCTION_NAME", funcName));
        envs.add(new CoreEnv("TVM_TARGET", target));
        addEnv(envs, "TVM_TARGET_NUM_CORES", targetNumCores);
        // Tuning must measure candidates with the thread count the schedules are built for.
        addEnv(envs, "TVM_NUM_THREADS", targetNumCores);
        addEnv(envs, "TVM_OPT_LEVEL", optimization.getOptLevel());
        addEnv(envs, "TVM_EXEC_MODE", optimization.getExecMode());
        addEnv(envs, "TVM_RELAX_PIPELINE", optimization.getRelaxPipeline());
        addEnv(envs, "TVM_TIR_PIPELINE", optimization.getTirPipeline());
        addEnv(envs, "TVM_CROSS_CC", crossCc);
        addEnv(envs, "TVM_CROSS_CC_OPTIONS", JacksonMapper.CUSTOM_OBJECT_MAPPER.valueToTree(crossCcOptions));
        addEnv(envs, "TVM_SYSTEM_LIB", optimization.getSystemLib());
        // In-pod path only: compile_model.py reads it as it is.
        addEnv(envs, "TVM_PARAMS_FILE", optimization.getParamsPath());
        addEnv(envs, "TVM_TAG", runSpec.getTag());
        boolean offlineCompile = Integer.valueOf(0).equals(optimization.getBenchmarkRuns())
            && tuning.getTuningMode() != TvmTuningMode.tune;
        if (cuda && offlineCompile) {
            envs.add(new CoreEnv("TVM_OFFLINE_CUDA_COMPILE", "true"));
        }
        addEnv(envs, "TVM_BENCHMARK_RUNS", optimization.getBenchmarkRuns());
        addTuningEnvironment(envs, runSpec, cpuCores, cuda);
        // Only store:// references can participate in entity lineage.
        if (irModelKey.startsWith(Keys.STORE_PREFIX)) {
            envs.add(new CoreEnv("TVM_SOURCE_IR_KEY", irModelKey));
        }

        envs.add(new CoreEnv("TVM_TASK_SCRIPT", COMPILE_SCRIPT));
        List<ContextSource> contextSources = TvmRunnerHelper.createContextSources(
            entrypoint,
            COMPILE_SCRIPT,
            TvmRunnerHelper.loadClasspath(TvmRunnerHelper.SCRIPTS_CLASSPATH + COMPILE_SCRIPT)
        );

        List<ContextRef> contextRefs = new ArrayList<>();
        contextRefs.add(TvmRunnerHelper.inputContextRef(irFolder, "input/"));
        if (
            tuning.getTuningMode() != null &&
            tuning.getTuningMode() != TvmTuningMode.off &&
            StringUtils.hasText(tuning.getTuningModelPath())
        ) {
            String tuningFolder = TvmRunnerHelper.resolveModelDir(tuning.getTuningModelPath(), modelManager);
            contextRefs.add(TvmRunnerHelper.inputContextRef(tuningFolder, "tuning-cache/"));
            envs.add(new CoreEnv("TVM_TUNING_DATABASE", homeDir + "/tuning-cache"));
        }

        String image = resolveImage(
            runSpec.getImage(),
            cuda ? properties.getCompilerCuda() : properties.getCompiler(),
            "no compiler image configured for this target: set run.image or configure the toolkit image"
        );

        return applyCommon(
            K8sJobRunnable.builder()
                .command("/bin/bash")
                .args(new String[] { homeDir + "/" + TvmRunnerHelper.ENTRYPOINT_NAME })
                .contextSources(contextSources)
                .build(),
            run,
            TvmCompileTaskSpec.KIND,
            funcName,
            image,
            envs,
            secretData,
            contextRefs,
            taskSpec
        );
    }

    static void validateTuning(TvmCompileRunSpec runSpec, Integer targetNumCores, Integer resourceCpuCores) {
        validateTuning(runSpec, targetNumCores, resourceCpuCores, false);
    }

    static void validateTuning(
        TvmCompileRunSpec runSpec,
        Integer targetNumCores,
        Integer resourceCpuCores,
        boolean cuda
    ) {
        var tuning = runSpec.getTuning();
        TvmTuningMode mode = Objects.requireNonNullElse(tuning.getTuningMode(), TvmTuningMode.off);
        if (mode == TvmTuningMode.off) return;
        if (mode == TvmTuningMode.apply) {
            if (!StringUtils.hasText(tuning.getTuningModelPath())) {
                throw new IllegalArgumentException("tuning_mode=apply requires tuning_model_path");
            }
            return;
        }
        if (tuning.getTuningTrials() == null) {
            throw new IllegalArgumentException("tuning_mode=tune requires tuning_trials");
        }
        if (cuda && Boolean.TRUE.equals(tuning.getTuningEnableCpuCacheFlush())) {
            throw new IllegalArgumentException("tuning_enable_cpu_cache_flush is not supported for CUDA tuning");
        }
        TvmTuningRunner runner = Objects.requireNonNullElse(tuning.getTuningRunner(), TvmTuningRunner.local);
        if (
            runner == TvmTuningRunner.rpc &&
            (!StringUtils.hasText(tuning.getRpcTrackerHost()) ||
                tuning.getRpcTrackerPort() == null ||
                !StringUtils.hasText(tuning.getRpcTrackerKey()))
        ) {
            throw new IllegalArgumentException(
                "tuning_runner=rpc requires rpc_tracker_host, rpc_tracker_port, and rpc_tracker_key"
            );
        }
        if (
            !cuda && runner == TvmTuningRunner.local &&
            targetNumCores != null &&
            resourceCpuCores != null &&
            targetNumCores > resourceCpuCores
        ) {
            throw new IllegalArgumentException(
                "target_num_cores exceeds the compile Job CPU resources for local tuning"
            );
        }
        if (
            tuning.getTuningWorkers() != null &&
            resourceCpuCores != null &&
            tuning.getTuningWorkers() > resourceCpuCores
        ) {
            throw new IllegalArgumentException("tuning_workers exceeds the compile Job CPU resources");
        }
    }

    static void addTuningEnvironment(List<CoreEnv> envs, TvmCompileRunSpec runSpec, Integer resourceCpuCores) {
        addTuningEnvironment(envs, runSpec, resourceCpuCores, false);
    }

    static void addTuningEnvironment(
        List<CoreEnv> envs,
        TvmCompileRunSpec runSpec,
        Integer resourceCpuCores,
        boolean cuda
    ) {
        var tuning = runSpec.getTuning();
        TvmTuningMode mode = Objects.requireNonNullElse(tuning.getTuningMode(), TvmTuningMode.off);
        addEnv(envs, "TVM_TUNING_MODE", mode);
        if (mode == TvmTuningMode.off) return;
        addEnv(envs, "TVM_ALLOW_PARTIAL_TUNING", tuning.getAllowPartialTuning());
        if (tuning.getTuningOps() != null && !tuning.getTuningOps().isEmpty()) {
            envs.add(new CoreEnv("TVM_TUNING_OPS", String.join(",", tuning.getTuningOps())));
        }
        if (mode == TvmTuningMode.apply) return;
        addEnv(envs, "TVM_TUNING_TRIALS", tuning.getTuningTrials());
        addEnv(envs, "TVM_MAX_TRIALS_PER_TASK", tuning.getMaxTrialsPerTask());
        addEnv(envs, "TVM_TUNING_TRIALS_PER_ITER", tuning.getTuningTrialsPerIter());
        addEnv(envs, "TVM_TUNING_RUNNER", tuning.getTuningRunner());
        addEnv(
            envs,
            "TVM_TUNING_WORKERS",
            tuning.getTuningWorkers() != null ? tuning.getTuningWorkers() : (cuda ? null : resourceCpuCores)
        );
        addEnv(envs, "TVM_TUNING_SEED", tuning.getTuningSeed());
        addEnv(envs, "TVM_TUNING_NUMBER", tuning.getTuningNumber());
        addEnv(envs, "TVM_TUNING_REPEAT", tuning.getTuningRepeat());
        addEnv(envs, "TVM_TUNING_MIN_REPEAT_MS", tuning.getTuningMinRepeatMs());
        addEnv(envs, "TVM_TUNING_ALLOC_REPEAT", tuning.getTuningAllocRepeat());
        addEnv(envs, "TVM_TUNING_BUILDER_TIMEOUT_SEC", tuning.getTuningBuilderTimeoutSec());
        if (tuning.getTuningRunner() == TvmTuningRunner.rpc) {
            addEnv(envs, "TVM_RPC_TRACKER_HOST", tuning.getRpcTrackerHost());
            addEnv(envs, "TVM_RPC_TRACKER_PORT", tuning.getRpcTrackerPort());
            addEnv(envs, "TVM_RPC_TRACKER_KEY", tuning.getRpcTrackerKey());
            addEnv(envs, "TVM_RPC_SESSION_TIMEOUT_SEC", tuning.getRpcSessionTimeoutSec());
        } else {
            addEnv(envs, "TVM_TUNING_RUNNER_TIMEOUT_SEC", tuning.getTuningRunnerTimeoutSec());
        }
        addEnv(envs, "TVM_TUNING_ENABLE_CPU_CACHE_FLUSH", tuning.getTuningEnableCpuCacheFlush());
    }
}
