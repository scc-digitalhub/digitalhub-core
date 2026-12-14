/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtime.tvm.status;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.commons.models.status.Status;
import it.smartcommunitylabdhub.framework.k8s.model.K8sServiceInfo;
import it.smartcommunitylabdhub.runs.specs.RunBaseStatus;
import java.io.Serializable;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
@SpecType(kind = "status.tvm", entity = Status.class)
public class TvmRunStatus extends RunBaseStatus {

    // Populated by tvm+serve only.
    private K8sServiceInfo service;

    @JsonProperty("inference_v2")
    private InferenceV2Service inferenceV2;

    @Override
    public void configure(Map<String, Serializable> data) {
        super.configure(data);
        TvmRunStatus s = mapper.convertValue(data, TvmRunStatus.class);
        this.service = s.getService();
        this.inferenceV2 = s.getInferenceV2();
    }

    public static TvmRunStatus with(Map<String, Serializable> data) {
        TvmRunStatus s = new TvmRunStatus();
        s.configure(data);
        return s;
    }
}
