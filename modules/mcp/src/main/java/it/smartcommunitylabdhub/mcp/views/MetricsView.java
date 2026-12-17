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
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.metrics.NumberOrNumberArray;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import it.smartcommunitylabdhub.mcp.tools.ToolArgs;
import it.smartcommunitylabdhub.metrics.MetricsQuery;
import it.smartcommunitylabdhub.metrics.service.MetricsService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

/**
 * metrics: {@code /{id}/metrics}, the names of the metrics of an object; metrics/&lt;name&gt;:
 * {@code /{id}/metrics/{name}}, one series truncated to its last {@code tail} points
 */
@Component
public class MetricsView implements McpView {

    public static final int TAIL = 100;
    public static final int MAX_TAIL = 1000;

    private final McpEntities entities;
    private final ObjectMapper objectMapper;

    public MetricsView(McpEntities entities, ObjectMapper objectMapper) {
        this.entities = entities;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return "metrics";
    }

    @Override
    public boolean supports(McpEntity<?> entity) {
        return entities.service(MetricsService.class, entity.type()) != null;
    }

    @Override
    public Object get(McpEntity<?> entity, BaseDTO dto, @Nullable String sub, ToolArgs args) throws Exception {
        MetricsService<?> service = entities.service(MetricsService.class, entity.type());

        if (sub == null) {
            //names only: no points
            MetricsQuery names = new MetricsQuery(null, null, null, null, null, 0);
            return Map.of("names", service.getMetrics(dto.getId(), names).keySet().stream().sorted().toList());
        }

        int tail = McpView.bounded(args, "tail", TAIL, MAX_TAIL);
        NumberOrNumberArray data = service.getMetrics(dto.getId(), sub);
        if (data == null) {
            throw new NoSuchEntityException("metric " + sub);
        }

        int total = 1;
        NumberOrNumberArray last = data;
        if (data.getPoints() != null) {
            total = data.getPoints().size();
            last = NumberOrNumberArray.ofPoints(tail(data.getPoints(), tail));
        } else if (data.getValues() != null) {
            total = data.getValues().size();
            last = new NumberOrNumberArray(tail(data.getValues(), tail));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", sub);
        result.put("data", objectMapper.convertValue(last, Object.class));
        result.put("total", total);
        result.put("truncated", total > tail);
        return result;
    }

    private static <T> List<T> tail(List<T> list, int tail) {
        return list.size() > tail ? List.copyOf(list.subList(list.size() - tail, list.size())) : list;
    }
}
