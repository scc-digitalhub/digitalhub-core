/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtime.tvm.specs.build;

import it.smartcommunitylabdhub.commons.annotations.common.SpecOf;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.framework.k8s.base.K8sFunctionTaskBaseSpec;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.runtime.tvm.TvmRuntime;
import it.smartcommunitylabdhub.tasks.Task;

import java.io.Serializable;
import java.util.Map;

@SpecType(kind = TvmBuildTaskSpec.KIND, entity = Task.class, uiSchema = "runtime-tvm/tvm-build/uiSchema.json")
@SpecOf(entity = Function.class, kind = TvmRuntime.RUNTIME)
public class TvmBuildTaskSpec extends K8sFunctionTaskBaseSpec {

    public static final String KIND = "tvm+build";

    public static TvmBuildTaskSpec with(Map<String, Serializable> data) {
        TvmBuildTaskSpec spec = new TvmBuildTaskSpec();
        spec.configure(data);
        return spec;
    }
}
