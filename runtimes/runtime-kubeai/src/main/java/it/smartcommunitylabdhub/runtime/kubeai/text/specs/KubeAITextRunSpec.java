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

package it.smartcommunitylabdhub.runtime.kubeai.text.specs;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import it.smartcommunitylabdhub.commons.annotations.common.SpecOf;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.commons.jackson.annotations.JsonSchemaIgnore;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.kubeai.base.KubeAIServeRunSpec;
import it.smartcommunitylabdhub.runtime.kubeai.text.KubeAITextRuntime;
import it.smartcommunitylabdhub.tasks.Task;
import java.io.Serializable;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@SpecType(kind = KubeAITextRunSpec.KIND, entity = Run.class)
@SpecOf(entity = Task.class, kind = KubeAITextServeTaskSpec.KIND)
@SpecOf(entity = Function.class, kind = KubeAITextRuntime.RUNTIME)
public class KubeAITextRunSpec extends KubeAIServeRunSpec {

    public static final String KIND = KubeAITextServeTaskSpec.KIND + ":run";

    @JsonSchemaIgnore
    @JsonUnwrapped
    private KubeAITextFunctionSpec functionSpec;

    @JsonUnwrapped
    private KubeAITextServeTaskSpec taskServeSpec;

    @Override
    public void configure(Map<String, Serializable> data) {
        super.configure(data);

        KubeAITextRunSpec spec = mapper.convertValue(data, KubeAITextRunSpec.class);
        this.functionSpec = spec.getFunctionSpec();
        this.taskServeSpec = spec.getTaskServeSpec();
    }

    public void setFunctionSpec(KubeAITextFunctionSpec functionSpec) {
        this.functionSpec = functionSpec;
    }

    public void setTaskServeSpec(KubeAITextServeTaskSpec taskServeSpec) {
        this.taskServeSpec = taskServeSpec;
    }

    public static KubeAITextRunSpec with(Map<String, Serializable> data) {
        KubeAITextRunSpec spec = new KubeAITextRunSpec();
        spec.configure(data);
        return spec;
    }
}
