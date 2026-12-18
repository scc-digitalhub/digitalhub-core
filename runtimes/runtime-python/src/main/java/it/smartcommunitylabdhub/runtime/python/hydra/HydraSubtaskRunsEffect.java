/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtime.python.hydra;

import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.annotations.common.EffectType;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.infrastructure.Effect;
import it.smartcommunitylabdhub.commons.models.queries.SearchCriteria;
import it.smartcommunitylabdhub.commons.models.queries.SearchFilter;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.core.queries.filters.BaseEntityFilter;
import it.smartcommunitylabdhub.core.queries.filters.BaseEntitySearchCriteria;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.lifecycle.RunState;
import it.smartcommunitylabdhub.runtime.python.hydra.specs.HydraJobRunSpec;
import it.smartcommunitylabdhub.runtime.python.hydra.specs.HydraSubtaskRunSpec;
import jakarta.annotation.Nullable;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Subtask runs are started by a hydra job run (`job_ref`) and live by themselves: the delete of the job run
 * requests their delete, through their own lifecycle. Nothing waits for them, and the function is not needed.
 */
@Slf4j
@EffectType(stages = { "onDeleting" }, type = Run.class, kinds = HydraJobRunSpec.KIND)
@Component
public class HydraSubtaskRunsEffect implements Effect<Run> {

    //resolved at call time: the run service depends on the run lifecycle
    private ObjectProvider<EntityService<Run>> runService;

    @Autowired
    public void setRunService(ObjectProvider<EntityService<Run>> runService) {
        this.runService = runService;
    }

    @Override
    public void process(String stage, Run run, @Nullable Serializable output) throws CoreRuntimeException {
        EntityService<Run> service = runService != null ? runService.getIfAvailable() : null;
        if (run == null || service == null) {
            return;
        }

        List<String> failed = new ArrayList<>();
        for (Run subtask : subtasks(run, service)) {
            String id = subtask.getId();
            try {
                Run current = service.find(id);
                if (current == null || RunState.DELETING.name().equals(state(current))) {
                    //gone, or already being deleted
                    continue;
                }

                log.debug("delete subtask run {} of hydra job run {}", id, run.getId());
                service.delete(id);
            } catch (StoreException | RuntimeException e) {
                log.error("error deleting subtask run {} of hydra job run {}: {}", id, run.getId(), e.getMessage());
                failed.add(id);
            }
        }

        if (!failed.isEmpty()) {
            //the request failed: the job run moves to ERROR, delete again
            throw new CoreRuntimeException("error deleting subtask runs " + failed);
        }
    }

    private List<Run> subtasks(Run run, EntityService<Run> service) {
        SearchFilter<Run> filter = BaseEntityFilter
            .<Run>builder()
            .criteria(
                List.of(
                    new BaseEntitySearchCriteria<>("kind", HydraSubtaskRunSpec.KIND, SearchCriteria.Operation.equal)
                )
            )
            .condition(SearchFilter.Condition.and)
            .build();

        try {
            return service
                .searchByProject(run.getProject(), filter)
                .stream()
                .filter(r -> run.getId().equals(new HydraSubtaskRunSpec(r.getSpec()).getJobRef()))
                .toList();
        } catch (StoreException e) {
            throw new CoreRuntimeException("error listing subtask runs of " + run.getId() + ": " + e.getMessage(), e);
        }
    }

    private String state(Run run) {
        return StatusFieldAccessor.with(run.getStatus()).getState();
    }
}
