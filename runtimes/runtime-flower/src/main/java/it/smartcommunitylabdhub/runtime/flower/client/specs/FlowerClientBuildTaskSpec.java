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

package it.smartcommunitylabdhub.runtime.flower.client.specs;

import it.smartcommunitylabdhub.commons.annotations.common.SpecOf;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.framework.k8s.base.K8sFunctionTaskBaseSpec;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.runtime.flower.client.FlowerClientRuntime;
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
@SpecType(kind = FlowerClientBuildTaskSpec.KIND, entity = Task.class)
@SpecOf(entity = Function.class, kind = FlowerClientRuntime.RUNTIME)
public class FlowerClientBuildTaskSpec extends K8sFunctionTaskBaseSpec {

    public static final String KIND = "flower-client+build";

    private List<String> instructions;

    public FlowerClientBuildTaskSpec(Map<String, Serializable> data) {
        configure(data);
    }

    @Override
    public void configure(Map<String, Serializable> data) {
        super.configure(data);

        FlowerClientBuildTaskSpec spec = mapper.convertValue(data, FlowerClientBuildTaskSpec.class);
        this.instructions = spec.getInstructions();
    }
}
