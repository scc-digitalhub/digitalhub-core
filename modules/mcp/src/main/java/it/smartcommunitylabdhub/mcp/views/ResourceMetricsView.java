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

package it.smartcommunitylabdhub.mcp.views;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import it.smartcommunitylabdhub.mcp.tools.ToolArgs;
import it.smartcommunitylabdhub.metrics.ResourceMetricsService;
import java.util.Map;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

/**
 * resource_metrics: {@code /{id}/resource_metrics} of projects and runs, a summary of the resources used
 */
@Component
public class ResourceMetricsView implements McpView {

    private static final String RUN = "run";

    private final McpEntities entities;
    private final ObjectMapper objectMapper;

    public ResourceMetricsView(McpEntities entities, ObjectMapper objectMapper) {
        this.entities = entities;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return "resource_metrics";
    }

    @Override
    public boolean supports(McpEntity<?> entity) {
        return (
            (McpEntities.PROJECT.equals(entity.name()) || RUN.equals(entity.name())) &&
            entities.service(ResourceMetricsService.class) != null
        );
    }

    @Override
    public Object get(McpEntity<?> entity, BaseDTO dto, @Nullable String sub, ToolArgs args) throws Exception {
        McpView.noSub(name(), sub);
        ResourceMetricsService service = entities.service(ResourceMetricsService.class);
        Object metrics = RUN.equals(entity.name())
            ? service.getResourceMetricsByRun(dto.getProject(), dto.getId())
            : service.getResourceMetricsByProject(dto.getId());
        return metrics != null ? objectMapper.convertValue(metrics, Map.class) : Map.of();
    }
}
