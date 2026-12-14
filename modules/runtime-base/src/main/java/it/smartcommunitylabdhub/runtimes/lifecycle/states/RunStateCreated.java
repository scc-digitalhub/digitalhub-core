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

package it.smartcommunitylabdhub.runtimes.lifecycle.states;

import it.smartcommunitylabdhub.commons.accessors.spec.RunSpecAccessor;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.fsm.FsmState;
import it.smartcommunitylabdhub.fsm.Transition;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.lifecycle.RunEvent;
import it.smartcommunitylabdhub.runs.lifecycle.RunState;
import it.smartcommunitylabdhub.runs.specs.RunBaseSpec;
import it.smartcommunitylabdhub.runs.specs.RunBaseStatus;
import it.smartcommunitylabdhub.runtimes.Runtime;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class RunStateCreated<
    S extends RunBaseSpec,
    Z extends RunBaseStatus,
    R extends RunRunnable
> extends BaseRunState<S, Z, R> {

    public RunStateCreated(Runtime<S, Z, R> runtime) {
        super(RunState.CREATED.name(), runtime);
    }

    @Override
    public FsmState<String, String, Run> build() {
        //define state
        String state = RunState.CREATED.name();

        //transitions
        List<Transition<String, String, Run>> txs = List.of(
            //(BUILD)->BUILT
            toBuilt().build(),
            //(READY)->READY
            toReady().build(),
            //(ERROR)->ERROR
            toError().build(),
            //(DELETE)->DELETING
            toDeleting().build()
        );

        return new FsmState<>(state, txs);
    }

    protected Transition.Builder<String, String, Run> toBuilt() {
        //(BUILD)->BUILT
        return new Transition.Builder<String, String, Run>()
            .event(RunEvent.BUILD.name())
            .actionable()
            .nextState(RunState.BUILT.name())
            .input(runnableType)
            .<R, R>withInternalLogic((currentState, nextState, event, run, i) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //build via runtime
                Optional.ofNullable(runtime.build(run)).ifPresent(spec -> run.setSpec(spec.toMap()));

                //callback for metadata update
                Optional.ofNullable(runtime.onBuilt(run)).ifPresent(meta ->
                    run.setMetadata(MapUtils.mergeMultipleMaps(run.getMetadata(), meta.toMap()))
                );

                return Optional.empty();
            });
    }
}
