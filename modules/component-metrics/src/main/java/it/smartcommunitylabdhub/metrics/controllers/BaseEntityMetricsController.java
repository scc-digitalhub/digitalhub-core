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

package it.smartcommunitylabdhub.metrics.controllers;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import it.smartcommunitylabdhub.commons.Keys;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.exceptions.SystemException;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.metrics.NumberOrNumberArray;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.metrics.MetricsQuery;
import it.smartcommunitylabdhub.metrics.service.MetricsService;
import jakarta.annotation.Nullable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Entity metrics, by name. Values are a number, number[], point ({@code {_time, step, value}}) or point[].
 *
 * GET without query parameters returns all the metrics (stored and embedded in the status); with any filter it
 * returns the stored metrics matching it. PUT replaces series, POST appends to them. Single metrics are addressed by
 * the rest of the path, so names may contain slashes: {@code /metrics/loss/train} is the metric {@code loss/train}.
 */
@Slf4j
@PreAuthorize(Keys.CONCRETE_CLASS_RULE)
public class BaseEntityMetricsController<D extends BaseDTO> {

    protected EntityService<D> entityService;
    protected MetricsService<D> metricsService;

    @Autowired
    public void setEntityService(EntityService<D> entityService) {
        this.entityService = entityService;
    }

    @Autowired
    public void setMetricsService(MetricsService<D> metricsService) {
        this.metricsService = metricsService;
    }

    @Operation(summary = "Get metrics info for a given entity, if available")
    @GetMapping(path = "/{id}/metrics", produces = "application/json; charset=UTF-8")
    public Map<String, NumberOrNumberArray> getMetrics(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @Parameter(description = "Metric names, a trailing * matches by prefix") @RequestParam(
            required = false
        ) @Nullable List<String> name,
        @Parameter(description = "From time (epoch millis), inclusive") @RequestParam(
            required = false
        ) @Nullable Long from,
        @Parameter(description = "To time (epoch millis), inclusive") @RequestParam(required = false) @Nullable Long to,
        @Parameter(description = "From step, inclusive") @RequestParam(required = false) @Nullable Long stepFrom,
        @Parameter(description = "To step, inclusive") @RequestParam(required = false) @Nullable Long stepTo,
        @Parameter(description = "Maximum number of points per metric") @RequestParam(
            required = false
        ) @Nullable Integer limit
    ) throws StoreException, SystemException {
        check(project, id);

        MetricsQuery query = query(name, from, to, stepFrom, stepTo, limit);
        return query != null ? metricsService.getMetrics(id, query) : metricsService.getMetrics(id);
    }

    @Operation(summary = "Store metrics info for a given entity, replacing the given metrics")
    @PutMapping(path = "/{id}/metrics", produces = "application/json; charset=UTF-8")
    public void storeMetrics(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @RequestBody Map<String, NumberOrNumberArray> data
    ) throws StoreException, SystemException {
        check(project, id);

        metricsService.saveMetrics(id, data);
    }

    @Operation(summary = "Append metrics info for a given entity, to the given metrics")
    @PostMapping(path = "/{id}/metrics", produces = "application/json; charset=UTF-8")
    public void appendMetrics(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @RequestBody Map<String, NumberOrNumberArray> data
    ) throws StoreException, SystemException {
        check(project, id);

        metricsService.appendMetrics(id, data);
    }

    @Operation(summary = "Delete metrics info for a given entity")
    @DeleteMapping(path = "/{id}/metrics", produces = "application/json; charset=UTF-8")
    public void deleteMetrics(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id
    ) throws StoreException, SystemException {
        check(project, id);

        metricsService.deleteMetrics(id);
    }

    /*
     * By name
     */

    @Operation(summary = "Get metrics info for a given entity and metric, if available")
    @GetMapping(path = "/{id}/metrics/{*name}", produces = "application/json; charset=UTF-8")
    public NumberOrNumberArray getMetricsByName(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @PathVariable @Valid @NotNull String name,
        @Parameter(description = "From time (epoch millis), inclusive") @RequestParam(
            required = false
        ) @Nullable Long from,
        @Parameter(description = "To time (epoch millis), inclusive") @RequestParam(required = false) @Nullable Long to,
        @Parameter(description = "From step, inclusive") @RequestParam(required = false) @Nullable Long stepFrom,
        @Parameter(description = "To step, inclusive") @RequestParam(required = false) @Nullable Long stepTo,
        @Parameter(description = "Maximum number of points") @RequestParam(required = false) @Nullable Integer limit
    ) throws StoreException, SystemException {
        check(project, id);

        MetricsQuery query = query(null, from, to, stepFrom, stepTo, limit);
        String metric = name(name);
        return query != null ? metricsService.getMetrics(id, metric, query) : metricsService.getMetrics(id, metric);
    }

    @Operation(summary = "Store metrics info for a given entity and metric, replacing it")
    @PutMapping(path = "/{id}/metrics/{*name}", produces = "application/json; charset=UTF-8")
    public void storeMetricsByName(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @PathVariable @Valid @NotNull String name,
        @RequestBody NumberOrNumberArray data
    ) throws StoreException, SystemException {
        check(project, id);

        metricsService.saveMetrics(id, name(name), data);
    }

    @Operation(summary = "Append metrics info for a given entity and metric")
    @PostMapping(path = "/{id}/metrics/{*name}", produces = "application/json; charset=UTF-8")
    public void appendMetricsByName(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @PathVariable @Valid @NotNull String name,
        @RequestBody NumberOrNumberArray data
    ) throws StoreException, SystemException {
        check(project, id);

        metricsService.appendMetrics(id, name(name), data);
    }

    @Operation(summary = "Delete metrics info for a given entity and metric")
    @DeleteMapping(path = "/{id}/metrics/{*name}", produces = "application/json; charset=UTF-8")
    public void deleteMetricsByName(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @PathVariable @Valid @NotNull String name
    ) throws StoreException, SystemException {
        check(project, id);

        metricsService.deleteMetrics(id, name(name));
    }

    /**
     * Metric name from the rest of the path: names may contain slashes (ex. loss/train).
     */
    private static String name(String path) {
        String name = path.startsWith("/") ? path.substring(1) : path;
        if (!StringUtils.hasText(name)) {
            throw new IllegalArgumentException("invalid metric name");
        }
        return name;
    }

    private void check(String project, String id) throws StoreException {
        D dto = entityService.get(id);

        //check for project and name match
        if (!dto.getProject().equals(project)) {
            throw new IllegalArgumentException("invalid project");
        }
    }

    private static @Nullable MetricsQuery query(
        @Nullable List<String> names,
        @Nullable Long from,
        @Nullable Long to,
        @Nullable Long stepFrom,
        @Nullable Long stepTo,
        @Nullable Integer limit
    ) {
        boolean filtered = (names != null && !names.isEmpty()) ||
        from != null ||
        to != null ||
        stepFrom != null ||
        stepTo != null ||
        limit != null;
        return filtered ? new MetricsQuery(names, from, to, stepFrom, stepTo, limit) : null;
    }
}
