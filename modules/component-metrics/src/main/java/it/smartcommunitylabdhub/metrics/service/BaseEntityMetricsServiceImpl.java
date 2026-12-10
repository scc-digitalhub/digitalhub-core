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

package it.smartcommunitylabdhub.metrics.service;

import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.exceptions.SystemException;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.metrics.MetricPoint;
import it.smartcommunitylabdhub.commons.models.metrics.NumberOrNumberArray;
import it.smartcommunitylabdhub.commons.models.status.StatusDTO;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.commons.utils.EntityUtils;
import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.metrics.MetricsQuery;
import it.smartcommunitylabdhub.metrics.MetricsStore;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;

/**
 * Entity metrics on a {@link MetricsStore}: series are stored as points, values are exchanged as
 * {@link NumberOrNumberArray} (bare values are expanded on write and compacted on read).
 */
@Slf4j
public class BaseEntityMetricsServiceImpl<D extends BaseDTO> implements MetricsService<D> {

    public static final int MAX_NAME_LENGTH = 255;

    private EntityService<D> entityService;
    private MetricsStore metricsStore;

    private int maxPoints = 100000;

    protected final Class<D> type;

    @Autowired
    public void setEntityService(EntityService<D> entityService) {
        this.entityService = entityService;
    }

    @Autowired
    public void setMetricsStore(MetricsStore metricsStore) {
        this.metricsStore = metricsStore;
    }

    @Autowired
    public void setMaxPoints(@Value("${metrics.max-points}") Integer maxPoints) {
        if (maxPoints != null && maxPoints > 0) {
            this.maxPoints = maxPoints;
        }
    }

    @SuppressWarnings("unchecked")
    protected BaseEntityMetricsServiceImpl() {
        // resolve generics type via subclass trick
        Type t = ((ParameterizedType) this.getClass().getGenericSuperclass()).getActualTypeArguments()[0];
        this.type = (Class<D>) t;
    }

    public BaseEntityMetricsServiceImpl(Class<D> type) {
        this.type = type;
    }

    @Override
    public Class<D> getType() {
        return type;
    }

    protected String getEntityName() {
        return EntityUtils.getEntityName(type).toLowerCase();
    }

    /*
     * Read
     */

    @Override
    public Map<String, NumberOrNumberArray> getMetrics(@NotNull String entityId)
        throws StoreException, SystemException {
        log.debug("fetch all metrics for {}", entityId);
        D entity = entityService.get(entityId);

        //stored metrics merged with embedded, status wins
        Map<String, NumberOrNumberArray> metrics = MapUtils.mergeMultipleMaps(
            compact(metricsStore.find(getEntityName(), entityId, null)),
            embedded(entity)
        );

        if (log.isTraceEnabled()) {
            log.trace("metrics: {}", metrics);
        }

        return metrics;
    }

    @Override
    public Map<String, NumberOrNumberArray> getMetrics(@NotNull String entityId, @NotNull MetricsQuery query)
        throws StoreException, SystemException {
        log.debug("query metrics for {}: {}", entityId, query);
        //check the entity exists
        entityService.get(entityId);

        return compact(metricsStore.find(getEntityName(), entityId, query));
    }

    @Override
    public @Nullable NumberOrNumberArray getMetrics(@NotNull String entityId, @NotNull String name)
        throws StoreException, SystemException {
        log.debug("fetch metric {} for {}", name, entityId);
        D entity = entityService.get(entityId);

        //embedded wins
        Map<String, NumberOrNumberArray> embedded = embedded(entity);
        if (embedded != null && embedded.containsKey(name)) {
            return embedded.get(name);
        }

        List<MetricPoint> stored = metricsStore.find(getEntityName(), entityId, name, null);
        return stored != null ? NumberOrNumberArray.fromPoints(stored) : null;
    }

    @Override
    public @Nullable NumberOrNumberArray getMetrics(
        @NotNull String entityId,
        @NotNull String name,
        @NotNull MetricsQuery query
    ) throws StoreException, SystemException {
        log.debug("query metric {} for {}: {}", name, entityId, query);
        //check the entity exists
        entityService.get(entityId);

        List<MetricPoint> stored = metricsStore.find(getEntityName(), entityId, name, query);
        return stored != null ? NumberOrNumberArray.fromPoints(stored) : null;
    }

    private Map<String, NumberOrNumberArray> compact(Map<String, List<MetricPoint>> stored) {
        Map<String, NumberOrNumberArray> result = new LinkedHashMap<>();
        stored.forEach((k, v) -> result.put(k, NumberOrNumberArray.fromPoints(v)));
        return result;
    }

    private @Nullable Map<String, NumberOrNumberArray> embedded(D entity) {
        if (entity instanceof StatusDTO statusEntity) {
            return StatusFieldAccessor.with(statusEntity.getStatus()).getMetrics();
        }

        return null;
    }

    /*
     * Write
     */

    @Override
    public void saveMetrics(@NotNull String entityId, @NotNull Map<String, NumberOrNumberArray> data)
        throws StoreException, SystemException {
        log.debug("save metrics for {}", entityId);
        write(entityId, data, false);
    }

    @Override
    public void appendMetrics(@NotNull String entityId, @NotNull Map<String, NumberOrNumberArray> data)
        throws StoreException, SystemException {
        log.debug("append metrics for {}", entityId);
        write(entityId, data, true);
    }

    @Override
    public void saveMetrics(@NotNull String entityId, @NotNull String name, @NotNull NumberOrNumberArray data)
        throws StoreException, SystemException {
        log.debug("save metric {} for {}", name, entityId);
        write(entityId, Map.of(name, data), false);
    }

    @Override
    public void appendMetrics(@NotNull String entityId, @NotNull String name, @NotNull NumberOrNumberArray data)
        throws StoreException, SystemException {
        log.debug("append metric {} for {}", name, entityId);
        write(entityId, Map.of(name, data), true);
    }

    private void write(String entityId, Map<String, NumberOrNumberArray> data, boolean append)
        throws StoreException, SystemException {
        if (log.isTraceEnabled()) {
            log.trace("data: {}", data);
        }
        if (data == null || data.isEmpty()) {
            return;
        }

        //validate everything before writing
        Map<String, List<MetricPoint>> series = new HashMap<>();
        long now = System.currentTimeMillis();
        int count = 0;
        for (Map.Entry<String, NumberOrNumberArray> entry : data.entrySet()) {
            String name = entry.getKey();
            if (!StringUtils.hasText(name) || name.length() > MAX_NAME_LENGTH) {
                throw new IllegalArgumentException("invalid metric name");
            }
            if (entry.getValue() == null) {
                throw new IllegalArgumentException("invalid metric " + name + ": missing value");
            }

            //bare values get steps on write, appended ones continue the stored steps
            long offset = append && entry.getValue().isBare()
                ? metricsStore.count(getEntityName(), entityId, name)
                : 0;
            List<MetricPoint> points = entry.getValue().toPoints(now, offset);
            count += points.size();
            if (count > maxPoints) {
                throw new IllegalArgumentException("metrics exceed the maximum number of points " + maxPoints);
            }

            series.put(name, points);
        }

        String project = entityService.get(entityId).getProject();
        for (Map.Entry<String, List<MetricPoint>> entry : series.entrySet()) {
            if (append) {
                metricsStore.append(project, getEntityName(), entityId, entry.getKey(), entry.getValue());
            } else {
                metricsStore.replace(project, getEntityName(), entityId, entry.getKey(), entry.getValue());
            }
        }
    }

    @Override
    public void deleteMetrics(@NotNull String entityId) throws StoreException, SystemException {
        log.debug("delete metrics for {}", entityId);
        //stored metrics only
        metricsStore.delete(getEntityName(), entityId);
    }

    @Override
    public void deleteMetrics(@NotNull String entityId, @NotNull String name) throws StoreException, SystemException {
        log.debug("delete metric {} for {}", name, entityId);
        //delete ONLY stored metrics
        metricsStore.delete(getEntityName(), entityId, name);
    }
}
