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

import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.exceptions.SystemException;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.metrics.NumberOrNumberArray;
import it.smartcommunitylabdhub.commons.services.EntityAwareService;
import it.smartcommunitylabdhub.metrics.MetricsQuery;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

/**
 * Metrics of an entity, by name. Values are exchanged as {@link NumberOrNumberArray}: bare values (number, number[])
 * or points (point, point[]).
 */
public interface MetricsService<T extends BaseDTO> extends EntityAwareService<T> {
    /**
     * All the metrics of an entity: stored series merged with the metrics embedded in the status (status wins).
     */
    Map<String, NumberOrNumberArray> getMetrics(@NotNull String entityId) throws StoreException, SystemException;

    /**
     * Stored metrics of an entity matching the query (status metrics are not included).
     */
    Map<String, NumberOrNumberArray> getMetrics(@NotNull String entityId, @NotNull MetricsQuery query)
        throws StoreException, SystemException;

    /**
     * Replace the given series, creating them when missing.
     */
    void saveMetrics(@NotNull String entityId, @NotNull Map<String, NumberOrNumberArray> data)
        throws StoreException, SystemException;

    /**
     * Append to the given series, creating them when missing.
     */
    void appendMetrics(@NotNull String entityId, @NotNull Map<String, NumberOrNumberArray> data)
        throws StoreException, SystemException;

    /**
     * Delete all the stored metrics of an entity.
     */
    void deleteMetrics(@NotNull String entityId) throws StoreException, SystemException;

    //name is the identifier for the specific metric within the entity

    /**
     * A metric: the stored series merged with the status (status wins), null when missing.
     */
    @Nullable
    NumberOrNumberArray getMetrics(@NotNull String entityId, @NotNull String name)
        throws StoreException, SystemException;

    /**
     * A stored metric matching the query (status metrics are not included), null when missing.
     */
    @Nullable
    NumberOrNumberArray getMetrics(@NotNull String entityId, @NotNull String name, @NotNull MetricsQuery query)
        throws StoreException, SystemException;

    /**
     * Replace a series, creating it when missing.
     */
    void saveMetrics(@NotNull String entityId, @NotNull String name, @NotNull NumberOrNumberArray data)
        throws StoreException, SystemException;

    /**
     * Append to a series, creating it when missing. Bare values continue the steps from the number of stored points.
     */
    void appendMetrics(@NotNull String entityId, @NotNull String name, @NotNull NumberOrNumberArray data)
        throws StoreException, SystemException;

    void deleteMetrics(@NotNull String entityId, @NotNull String name) throws StoreException, SystemException;
}
