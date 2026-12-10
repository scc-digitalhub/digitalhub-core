/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.metrics;

import jakarta.annotation.Nullable;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * Filters on stored metrics. Every field is optional:
 * <ul>
 * <li>names: series names; a name ending with {@code *} matches by prefix ({@code loss/*}, {@code *} for all)</li>
 * <li>from, to: time range (epoch millis), both inclusive</li>
 * <li>stepFrom, stepTo: step range, both inclusive; points without a step are excluded when set</li>
 * <li>limit: maximum number of points per series, in order</li>
 * </ul>
 */
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Getter
@ToString
public class MetricsQuery {

    public static final String PREFIX_WILDCARD = "*";

    @Nullable
    private List<String> names;

    @Nullable
    private Long from;

    @Nullable
    private Long to;

    @Nullable
    private Long stepFrom;

    @Nullable
    private Long stepTo;

    @Nullable
    private Integer limit;
}
