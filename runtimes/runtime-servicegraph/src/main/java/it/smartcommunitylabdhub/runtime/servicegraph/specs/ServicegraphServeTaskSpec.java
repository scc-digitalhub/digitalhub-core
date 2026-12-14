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

package it.smartcommunitylabdhub.runtime.servicegraph.specs;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import it.smartcommunitylabdhub.commons.annotations.common.SpecOf;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.framework.k8s.base.K8sFunctionTaskBaseSpec;
import it.smartcommunitylabdhub.framework.k8s.objects.CorePort;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreServiceType;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.runtime.servicegraph.ServicegraphRuntime;
import it.smartcommunitylabdhub.tasks.Task;
import jakarta.validation.constraints.Min;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@SpecType(kind = ServicegraphServeTaskSpec.KIND, entity = Task.class)
@SpecOf(entity = Function.class, kind = ServicegraphRuntime.RUNTIME)
public class ServicegraphServeTaskSpec extends K8sFunctionTaskBaseSpec {

    public static final String KIND = ServicegraphRuntime.RUNTIME + "+serve";

    @JsonProperty("replicas")
    @Min(0)
    private Integer replicas;

    @JsonProperty("service_ports")
    private List<CorePort> servicePorts;

    @JsonProperty(value = "service_type", defaultValue = "ClusterIP")
    @Schema(defaultValue = "ClusterIP")
    private CoreServiceType serviceType;

    @JsonProperty("service_name")
    private String serviceName;

    public ServicegraphServeTaskSpec(Map<String, Serializable> data) {
        configure(data);
    }

    @Override
    public void configure(Map<String, Serializable> data) {
        super.configure(data);

        ServicegraphServeTaskSpec spec = mapper.convertValue(data, ServicegraphServeTaskSpec.class);

        this.replicas = spec.getReplicas();
        this.setServiceType(spec.getServiceType());
        this.setServiceName(spec.getServiceName());
        this.setServicePorts(spec.getServicePorts());
    }
}
