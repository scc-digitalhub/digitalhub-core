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

package it.smartcommunitylabdhub.mcp.entities;

import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.lifecycle.LifecycleManager;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.lifecycle.RunEvent;
import it.smartcommunitylabdhub.runs.lifecycle.RunState;
import it.smartcommunitylabdhub.runs.specs.RunBaseSpec;

/**
 * Runs: created as the API creates them (RunContextController), managed runs are built and run at create.
 * A failed build leaves the run in ERROR, returned as is.
 */
public class RunServiceEntity extends ServiceEntity<Run> {

    private final LifecycleManager<Run> lifecycleManager;

    public RunServiceEntity(EntityService<Run> service, LifecycleManager<Run> lifecycleManager) {
        super(service, null, true);
        this.lifecycleManager = lifecycleManager;
    }

    @Override
    public Run create(Run dto) throws Exception {
        Run run = super.create(dto);

        if (run != null && RunState.CREATED.name().equals(StatusFieldAccessor.with(run.getStatus()).getState())) {
            //if !local then also build+run
            RunBaseSpec runBaseSpec = new RunBaseSpec();
            runBaseSpec.configure(run.getSpec());

            if (Boolean.FALSE.equals(runBaseSpec.getLocalExecution())) {
                run = lifecycleManager.perform(run, RunEvent.BUILD.name());

                //run only when built
                if (RunState.BUILT.name().equals(StatusFieldAccessor.with(run.getStatus()).getState())) {
                    run = lifecycleManager.perform(run, RunEvent.RUN.name());
                }
            }
        }

        return run;
    }
}
