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

package it.smartcommunitylabdhub.runtime.sklearn.specs;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;
import it.smartcommunitylabdhub.commons.annotations.common.SpecOf;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.commons.jackson.annotations.JsonSchemaIgnore;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.specs.RunBaseSpec;
import it.smartcommunitylabdhub.runtime.sklearn.SklearnServeRuntime;
import it.smartcommunitylabdhub.tasks.Task;
import jakarta.validation.constraints.Pattern;
import java.io.Serializable;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@SpecType(kind = SklearnServeRunSpec.KIND, entity = Run.class)
@SpecOf(entity = Task.class, kind = SklearnServeTaskSpec.KIND)
@SpecOf(entity = Function.class, kind = SklearnServeRuntime.RUNTIME)
public class SklearnServeRunSpec extends RunBaseSpec {

    public static final String KIND = SklearnServeTaskSpec.KIND + ":run";

    @JsonSchemaIgnore
    @JsonUnwrapped
    private SklearnServeFunctionSpec functionSpec;

    @JsonUnwrapped
    private SklearnServeTaskSpec taskServeSpec;

    @JsonProperty("path")
    @Pattern(regexp = "^(store://([^/]+)/model/sklearn/.*)|.*\\.pkl$|.*\\.joblib$")
    @Schema(title = "fields.path.title", description = "fields.sklearn.path.description")
    private String path;

    @Override
    public void configure(Map<String, Serializable> data) {
        super.configure(data);

        SklearnServeRunSpec spec = mapper.convertValue(data, SklearnServeRunSpec.class);

        this.functionSpec = spec.getFunctionSpec();
        this.taskServeSpec = spec.getTaskServeSpec();
        this.path = spec.getPath();
    }

    public void setFunctionSpec(SklearnServeFunctionSpec functionSpec) {
        this.functionSpec = functionSpec;
    }

    public void setTaskServeSpec(SklearnServeTaskSpec taskServeSpec) {
        this.taskServeSpec = taskServeSpec;
    }

    public static SklearnServeRunSpec with(Map<String, Serializable> data) {
        SklearnServeRunSpec spec = new SklearnServeRunSpec();
        spec.configure(data);
        return spec;
    }
}
