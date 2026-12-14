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

package it.smartcommunitylabdhub.runtime.mlflow.specs;

import it.smartcommunitylabdhub.commons.annotations.common.SpecOf;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.framework.k8s.base.K8sFunctionTaskBaseSpec;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.runtime.mlflow.MlflowServeRuntime;
import it.smartcommunitylabdhub.tasks.Task;

import java.io.Serializable;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@SpecType(kind = MlflowBuildTaskSpec.KIND, entity = Task.class)
@SpecOf(entity = Function.class, kind = MlflowServeRuntime.RUNTIME)
public class MlflowBuildTaskSpec extends K8sFunctionTaskBaseSpec {

    public static final String KIND = MlflowServeRuntime.RUNTIME + "+build";

    private List<String> instructions;

    public static MlflowBuildTaskSpec with(Map<String, Serializable> data) {
        MlflowBuildTaskSpec spec = new MlflowBuildTaskSpec();
        spec.configure(data);
        return spec;
    }
}
