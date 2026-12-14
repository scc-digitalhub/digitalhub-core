/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtime.tvm.specs.serve;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;
import it.smartcommunitylabdhub.commons.annotations.common.SpecOf;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.commons.jackson.annotations.JsonSchemaIgnore;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreServiceType;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.tvm.TvmRuntime;
import it.smartcommunitylabdhub.runtime.tvm.specs.TvmFunctionSpec;
import it.smartcommunitylabdhub.runtime.tvm.specs.TvmRunSpec;
import it.smartcommunitylabdhub.tasks.Task;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.io.Serializable;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@SpecType(kind = TvmServeRunSpec.KIND, entity = Run.class, uiSchema = "runtime-tvm/tvm-serve-run/uiSchema.json")
@SpecOf(entity = Task.class, kind = TvmServeTaskSpec.KIND)
@SpecOf(entity = Function.class, kind = TvmRuntime.RUNTIME)
public final class TvmServeRunSpec extends TvmRunSpec {

    public static final String KIND = TvmServeTaskSpec.KIND + ":run";

    @JsonSchemaIgnore
    @JsonUnwrapped
    private TvmFunctionSpec functionSpec;

    @JsonUnwrapped
    private TvmServeTaskSpec taskServeSpec;

    // Pin a specific compiled model version, independent of other compilations.
    public static final String COMPILED_PATH_REGEX = "^store://[^/]+/model/tvm-so/[^/:]+:[^/]+$";

    @JsonProperty("so_model_path")
    @Pattern(regexp = COMPILED_PATH_REGEX)
    @Schema(nullable = true, title = "Compiled Model", description = "Optional versioned tvm-so override. Omit to use the compiled model for the current IR and serving target.")
    private String soModelPath;

    @JsonProperty("target_architecture")
    @Schema(title = "Serving target", description = "Concrete preset from runtime-tvm.yaml, usually supplied by the platform profile. Used when so_model_path is omitted.")
    private String targetArchitecture;

    // Restrict characters because the name is used in URLs and generated YAML.
    @JsonProperty("served_name")
    @Pattern(regexp = "^[a-zA-Z0-9]([a-zA-Z0-9._-]*[a-zA-Z0-9])?$")
    @Schema(title = "Served Model Name", description = "Name of the model in the API, /v2/models/<name>; empty uses the function name.")
    private String servedName;

    @JsonProperty("image")
    @Schema(title = "Serve Image", description = "Optional override for the CPU or CUDA serving image selected from the compiled model target.")
    private String image;

    @JsonProperty("replicas")
    @Min(1)
    @Schema(title = "Replicas", description = "Number of pods that serve the model.")
    private Integer replicas;

    @JsonProperty("workers")
    @Min(1)
    @Schema(title = "Workers", description = "Requests handled in parallel by each pod; each worker loads its own copy of the model.")
    private Integer workers;

    @JsonProperty(value = "service_type", defaultValue = "ClusterIP")
    @Schema(title = "Service Type", description = "Kubernetes Service type: ClusterIP, NodePort or LoadBalancer.", defaultValue = "ClusterIP")
    private CoreServiceType serviceType;

    @JsonProperty("service_name")
    @Schema(title = "Service Name", description = "Extra Service name, <function>-<service name>.")
    private String serviceName;

    @Override
    public void configure(Map<String, Serializable> data) {
        Map<String, Serializable> normalized = normalizeModelPath(data, "so_model_path");
        super.configure(normalized);
        TvmServeRunSpec spec = mapper.convertValue(normalized, TvmServeRunSpec.class);
        this.functionSpec = spec.getFunctionSpec();
        this.taskServeSpec = spec.getTaskServeSpec();
        this.soModelPath = spec.getSoModelPath();
        this.targetArchitecture = spec.getTargetArchitecture();
        this.servedName = spec.getServedName();
        this.image = spec.getImage();
        this.replicas = spec.getReplicas();
        this.workers = spec.getWorkers();
        this.serviceType = spec.getServiceType();
        this.serviceName = spec.getServiceName();
    }

    public static TvmServeRunSpec with(Map<String, Serializable> data) {
        TvmServeRunSpec spec = new TvmServeRunSpec();
        spec.configure(data);
        return spec;
    }
}
