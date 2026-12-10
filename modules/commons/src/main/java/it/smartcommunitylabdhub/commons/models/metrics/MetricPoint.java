/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.models.metrics;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/**
 * A single metric observation: the value, when it was observed (epoch millis) and an optional step (ex. batch,
 * epoch, iteration). Steps are free: optional, in any order, with gaps.
 */
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
@Getter
@Setter
@ToString
@EqualsAndHashCode
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({ MetricPoint.TIME, MetricPoint.STEP, MetricPoint.VALUE })
public class MetricPoint implements Serializable {

    public static final String TIME = "_time";
    public static final String STEP = "step";
    public static final String VALUE = "value";

    @JsonProperty(TIME)
    private Long time;

    @JsonProperty(STEP)
    private Long step;

    @JsonProperty(VALUE)
    private Double value;
}
