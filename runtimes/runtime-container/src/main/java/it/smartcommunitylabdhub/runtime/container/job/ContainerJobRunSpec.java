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

package it.smartcommunitylabdhub.runtime.container.job;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import it.smartcommunitylabdhub.commons.annotations.common.SpecOf;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.commons.jackson.annotations.JsonSchemaIgnore;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.container.ContainerRuntime;
import it.smartcommunitylabdhub.runtime.container.specs.ContainerFunctionSpec;
import it.smartcommunitylabdhub.runtime.container.specs.ContainerRunSpec;
import it.smartcommunitylabdhub.tasks.Task;
import java.io.Serializable;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@SpecType(kind = ContainerJobRunSpec.KIND, entity = Run.class)
@SpecOf(entity = Task.class, kind = ContainerJobTaskSpec.KIND)
@SpecOf(entity = Function.class, kind = ContainerRuntime.RUNTIME)
public class ContainerJobRunSpec extends ContainerRunSpec {

    public static final String KIND = ContainerJobTaskSpec.KIND + ":run";

    @JsonSchemaIgnore
    @JsonUnwrapped
    private ContainerFunctionSpec functionSpec;

    @JsonUnwrapped
    private ContainerJobTaskSpec taskJobSpec;

    public ContainerJobRunSpec(Map<String, Serializable> data) {
        configure(data);
    }

    @Override
    public void configure(Map<String, Serializable> data) {
        super.configure(data);

        ContainerJobRunSpec spec = mapper.convertValue(data, ContainerJobRunSpec.class);
        this.functionSpec = spec.getFunctionSpec();
        this.taskJobSpec = spec.getTaskJobSpec();
    }

    public void setFunctionSpec(ContainerFunctionSpec functionSpec) {
        this.functionSpec = functionSpec;
    }

    public void setTaskJobSpec(ContainerJobTaskSpec taskJobSpec) {
        this.taskJobSpec = taskJobSpec;
    }
}
