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

package it.smartcommunitylabdhub.commons.models.metrics;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/**
 * A metric series as exchanged with clients, in one of four forms:
 * <ul>
 * <li>{@code number}: a bare single value</li>
 * <li>{@code number[]}: bare values, in order</li>
 * <li>{@code point}: a single point ({@link MetricPoint})</li>
 * <li>{@code point[]}: points</li>
 * </ul>
 * Series are stored as points: bare values are expanded with the same time and steps {@code 0..n-1}
 * ({@link #toPoints(long, long)}), and stored points are compacted back to the bare forms when they match that
 * shape ({@link #fromPoints(List)}).
 */
@NoArgsConstructor
@Getter
@Setter
@ToString
@JsonSerialize(using = NumberOrNumberArrayJacksonSerializer.class)
@JsonDeserialize(using = NumberOrNumberArrayJacksonDeserializer.class)
public class NumberOrNumberArray implements Serializable {

    private Double value;

    private List<Double> values;

    private MetricPoint point;

    private List<MetricPoint> points;

    public NumberOrNumberArray(List<Double> values) {
        this.values = values;
    }

    public NumberOrNumberArray(Double value) {
        this.value = value;
    }

    public NumberOrNumberArray(MetricPoint point) {
        this.point = point;
    }

    public static NumberOrNumberArray ofPoints(List<MetricPoint> points) {
        NumberOrNumberArray n = new NumberOrNumberArray();
        n.setPoints(points);
        return n;
    }

    /**
     * Bare forms (number, number[]) carry only values: time and steps are assigned on write.
     */
    public boolean isBare() {
        return point == null && points == null;
    }

    /**
     * Expand to points, in order. Bare values get the given time and consecutive steps starting from stepOffset;
     * points keep their own fields, with the given time when missing.
     *
     * @param time default time (epoch millis)
     * @param stepOffset first step for bare values
     * @return the points
     */
    public List<MetricPoint> toPoints(long time, long stepOffset) {
        List<MetricPoint> list = new ArrayList<>();
        if (value != null) {
            list.add(new MetricPoint(time, stepOffset, value));
        } else if (values != null) {
            long step = stepOffset;
            for (Double v : values) {
                if (v == null) {
                    throw new IllegalArgumentException("invalid metric: null value");
                }
                list.add(new MetricPoint(time, step++, v));
            }
        } else if (point != null) {
            list.add(withTime(point, time));
        } else if (points != null) {
            for (MetricPoint p : points) {
                list.add(withTime(p, time));
            }
        }

        return list;
    }

    private static MetricPoint withTime(MetricPoint p, long time) {
        if (p == null || p.getValue() == null) {
            throw new IllegalArgumentException("invalid metric: missing value");
        }
        return new MetricPoint(p.getTime() != null ? p.getTime() : time, p.getStep(), p.getValue());
    }

    /**
     * Compact stored points, in order. When all the points share the same time and have steps {@code 0..n-1} in
     * order they are bare values: a number for one point, number[] otherwise. Any other series is a point for one
     * point, point[] otherwise. An empty series is an empty number[].
     *
     * @param points stored points, in order
     * @return the series
     */
    public static NumberOrNumberArray fromPoints(List<MetricPoint> points) {
        if (points == null || points.isEmpty()) {
            return new NumberOrNumberArray(new ArrayList<>());
        }

        Long time = points.get(0).getTime();
        boolean bare = true;
        for (int i = 0; i < points.size() && bare; i++) {
            MetricPoint p = points.get(i);
            bare = p.getStep() != null && p.getStep() == i && Objects.equals(p.getTime(), time);
        }

        if (bare) {
            return points.size() == 1
                ? new NumberOrNumberArray(points.get(0).getValue())
                : new NumberOrNumberArray(points.stream().map(MetricPoint::getValue).toList());
        }

        return points.size() == 1 ? new NumberOrNumberArray(points.get(0)) : ofPoints(points);
    }
}
