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

package it.smartcommunitylabdhub.runtime.python.openinference.specs;

import it.smartcommunitylabdhub.commons.annotations.common.SpecOf;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.runtime.python.openinference.OpeninferenceRuntime;
import it.smartcommunitylabdhub.runtime.python.serve.PythonServeTaskSpec;
import it.smartcommunitylabdhub.tasks.Task;

import java.io.Serializable;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@SpecType(kind = OpeninferenceServeTaskSpec.KIND, entity = Task.class)
@SpecOf(entity = Function.class, kind = OpeninferenceRuntime.RUNTIME)
public class OpeninferenceServeTaskSpec extends PythonServeTaskSpec {

    public static final String KIND = OpeninferenceRuntime.RUNTIME + "+serve";

    public OpeninferenceServeTaskSpec(Map<String, Serializable> data) {
        configure(data);
    }
}
