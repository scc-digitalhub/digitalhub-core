/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.workflows.lifecycle;

import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.core.lifecycle.BaseLifecycleManager;
import it.smartcommunitylabdhub.workflows.Workflow;
import it.smartcommunitylabdhub.workflows.service.WorkflowRunsFinalizer;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Workflow lifecycle: delete runs the finalizers (runs, then tasks) as detached effects of DELETING, then
 * concludes once no run is left, for every caller of perform(DELETE)
 */
@Service
@Slf4j
public class WorkflowLifecycleManager extends BaseLifecycleManager<Workflow> {

    //lazy: the finalizer depends on the run service
    private ObjectProvider<WorkflowRunsFinalizer> runsFinalizer;

    @Autowired
    public void setRunsFinalizer(ObjectProvider<WorkflowRunsFinalizer> runsFinalizer) {
        this.runsFinalizer = runsFinalizer;
    }

    @Override
    public <I extends Serializable, R extends Serializable> Workflow perform(
        @NotNull Workflow dto,
        @NotNull String event,
        I input,
        BiConsumer<Workflow, R> effect
    ) {
        BiConsumer<Workflow, R> callback = (workflow, output) -> {
            if (WorkflowEvents.DELETE.name().equals(event) && WorkflowState.DELETING.name().equals(state(workflow))) {
                conclude(workflow);
            }

            //if provided, execute the effect
            if (effect != null) {
                effect.accept(workflow, output);
            }
        };

        return super.perform(dto, event, input, callback);
    }

    private void conclude(Workflow workflow) {
        WorkflowRunsFinalizer finalizer = runsFinalizer != null ? runsFinalizer.getIfAvailable() : null;
        List<String> runs = finalizer != null ? finalizer.remaining(workflow) : List.of();

        if (runs.contains(WorkflowState.ERROR.name())) {
            log.debug("workflow {} has runs in error, move to error", workflow.getId());
            workflow.setStatus(MapUtils.mergeMultipleMaps(workflow.getStatus(), Map.of("message", "runs in error")));
            handle(workflow, WorkflowState.ERROR.name());
        } else if (!runs.isEmpty()) {
            //runs left: run the detached delete again, later
            log.debug("workflow {} has {} runs left, delete again", workflow.getId(), runs.size());
            perform(workflow, WorkflowEvents.DELETE.name());
        } else {
            log.debug("workflow {} has no runs left, complete delete", workflow.getId());
            handle(workflow, WorkflowState.DELETED.name());
        }
    }
}
