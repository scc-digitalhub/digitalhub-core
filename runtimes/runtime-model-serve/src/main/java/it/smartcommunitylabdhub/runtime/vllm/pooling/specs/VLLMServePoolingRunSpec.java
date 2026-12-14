/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

/*
 * Copyright 2025 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package it.smartcommunitylabdhub.runtime.vllm.pooling.specs;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import it.smartcommunitylabdhub.commons.annotations.common.SpecOf;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.commons.jackson.annotations.JsonSchemaIgnore;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.vllm.base.specs.VLLMServeRunSpec;
import it.smartcommunitylabdhub.runtime.vllm.pooling.VLLMServePoolingRuntime;
import it.smartcommunitylabdhub.tasks.Task;
import java.io.Serializable;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@SpecType(kind = VLLMServePoolingRunSpec.KIND, entity = Run.class)
@SpecOf(entity = Task.class, kind = VLLMServePoolingServeTaskSpec.KIND)
@SpecOf(entity = Function.class, kind = VLLMServePoolingRuntime.RUNTIME)
public class VLLMServePoolingRunSpec extends VLLMServeRunSpec {

    public static final String KIND = VLLMServePoolingServeTaskSpec.KIND + ":run";

    @JsonSchemaIgnore
    @JsonUnwrapped
    private VLLMServePoolingFunctionSpec functionSpec;

    @JsonUnwrapped
    private VLLMServePoolingServeTaskSpec taskServeSpec;

    @Override
    public void configure(Map<String, Serializable> data) {
        super.configure(data);

        VLLMServePoolingRunSpec spec = mapper.convertValue(data, VLLMServePoolingRunSpec.class);
        this.functionSpec = spec.getFunctionSpec();
        this.taskServeSpec = spec.getTaskServeSpec();
    }

    public void setFunctionSpec(VLLMServePoolingFunctionSpec functionSpec) {
        this.functionSpec = functionSpec;
    }

    public void setTaskServeSpec(VLLMServePoolingServeTaskSpec taskServeSpec) {
        this.taskServeSpec = taskServeSpec;
    }

    public static VLLMServePoolingRunSpec with(Map<String, Serializable> data) {
        VLLMServePoolingRunSpec spec = new VLLMServePoolingRunSpec();
        spec.configure(data);
        return spec;
    }
}
