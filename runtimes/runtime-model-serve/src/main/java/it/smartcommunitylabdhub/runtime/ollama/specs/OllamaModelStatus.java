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

package it.smartcommunitylabdhub.runtime.ollama.specs;

import com.fasterxml.jackson.annotation.JsonProperty;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.commons.models.base.BaseSpec;
import it.smartcommunitylabdhub.commons.models.status.Status;
import it.smartcommunitylabdhub.runtime.ollama.models.ModelDetail;
import java.io.Serializable;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@SpecType(kind = "status.ollama", entity = Status.class)
public class OllamaModelStatus extends BaseSpec implements Status {

    @JsonProperty("ollama")
    private ModelDetail ollama;

    @Override
    public void configure(Map<String, Serializable> data) {
        OllamaModelStatus spec = mapper.convertValue(data, OllamaModelStatus.class);
        this.ollama = spec.getOllama();
    }

    public static OllamaModelStatus with(Map<String, Serializable> data) {
        OllamaModelStatus spec = new OllamaModelStatus();
        spec.configure(data);

        return spec;
    }
}
