/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.metrics;

import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.models.metrics.MetricPoint;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;

/**
 * Store for entity metrics: one series per (entity name, entity id, name), one row per point.
 *
 * Points are returned ordered by time, then step (points without a step last). Operations a store can not perform
 * (ex. an unsupported filter) fail with an {@link IllegalArgumentException}.
 */
public interface MetricsStore {
    /**
     * Find the series of an entity, by name.
     *
     * @return series name to points, empty series included
     */
    Map<String, List<MetricPoint>> find(
        @NotNull String entityName,
        @NotNull String entityId,
        @Nullable MetricsQuery query
    ) throws StoreException;

    /**
     * Find a single series, by exact name.
     *
     * @return the points, or null when the series does not exist
     */
    @Nullable
    List<MetricPoint> find(
        @NotNull String entityName,
        @NotNull String entityId,
        @NotNull String name,
        @Nullable MetricsQuery query
    ) throws StoreException;

    /**
     * Count the points of a series (0 when missing).
     */
    long count(@NotNull String entityName, @NotNull String entityId, @NotNull String name) throws StoreException;

    /**
     * Append points to a series, creating it when missing.
     */
    void append(
        @NotNull String project,
        @NotNull String entityName,
        @NotNull String entityId,
        @NotNull String name,
        @NotNull List<MetricPoint> points
    ) throws StoreException;

    /**
     * Replace all the points of a series, creating it when missing.
     */
    void replace(
        @NotNull String project,
        @NotNull String entityName,
        @NotNull String entityId,
        @NotNull String name,
        @NotNull List<MetricPoint> points
    ) throws StoreException;

    /**
     * Delete a series with its points.
     */
    void delete(@NotNull String entityName, @NotNull String entityId, @NotNull String name) throws StoreException;

    /**
     * Delete all the series of an entity with their points.
     */
    void delete(@NotNull String entityName, @NotNull String entityId) throws StoreException;
}
