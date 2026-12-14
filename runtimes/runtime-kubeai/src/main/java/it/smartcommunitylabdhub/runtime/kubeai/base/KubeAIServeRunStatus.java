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

package it.smartcommunitylabdhub.runtime.kubeai.base;

import com.fasterxml.jackson.annotation.JsonInclude;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.commons.models.status.Status;
import it.smartcommunitylabdhub.framework.k8s.model.K8sServiceInfo;
import it.smartcommunitylabdhub.runs.specs.RunBaseStatus;
import it.smartcommunitylabdhub.runtime.kubeai.models.OpenAIService;
import java.io.Serializable;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
@SpecType(kind = "status.kubeai", entity = Status.class)
public class KubeAIServeRunStatus extends RunBaseStatus {

    private OpenAIService openai;
    private K8sServiceInfo service;

    @Override
    public void configure(Map<String, Serializable> data) {
        super.configure(data);

        KubeAIServeRunStatus spec = mapper.convertValue(data, KubeAIServeRunStatus.class);
        this.openai = spec.getOpenai();
        this.service = spec.getService();
    }

    public static KubeAIServeRunStatus with(Map<String, Serializable> data) {
        KubeAIServeRunStatus spec = new KubeAIServeRunStatus();
        spec.configure(data);

        return spec;
    }
}
