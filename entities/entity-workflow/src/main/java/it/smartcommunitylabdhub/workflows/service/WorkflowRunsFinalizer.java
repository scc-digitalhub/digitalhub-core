/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.workflows.service;

import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.annotations.common.EffectType;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.infrastructure.Effect;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.workflows.Workflow;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.filters.RunEntityFilter;
import jakarta.annotation.Nullable;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Workflow finalizer: the runs of the workflow are its children, deleted first through their own lifecycle.
 * The workflow lifecycle manager concludes the delete once none is left.
 */
@Slf4j
@EffectType(stages = { "onDeleting" }, type = Workflow.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@Component
public class WorkflowRunsFinalizer implements Effect<Workflow> {

    private static final String STATE_DELETING = "DELETING";

    //resolved at call time: the run service depends on the run lifecycle, which depends on workflows
    private ObjectProvider<EntityService<Run>> runService;

    @Autowired
    public void setRunService(ObjectProvider<EntityService<Run>> runService) {
        this.runService = runService;
    }

    @Override
    public void process(String stage, Workflow workflow, @Nullable Serializable output) throws CoreRuntimeException {
        EntityService<Run> service = service();
        if (workflow == null || service == null) {
            return;
        }

        log.debug("finalize runs of workflow {}", workflow.getId());

        //request the delete of every run not already being deleted: idempotent on every pass
        List<String> failed = new ArrayList<>();
        for (Run run : runs(workflow, service)) {
            if (STATE_DELETING.equals(state(run))) {
                continue;
            }

            try {
                log.debug("delete run {} of workflow {}", run.getId(), workflow.getId());
                service.delete(run.getId());
            } catch (StoreException | RuntimeException e) {
                log.error("error deleting run {} of workflow {}: {}", run.getId(), workflow.getId(), e.getMessage());
                failed.add(run.getId());
            }
        }

        if (!failed.isEmpty()) {
            //the request failed: the workflow moves to ERROR, delete again
            throw new CoreRuntimeException("error deleting runs " + failed);
        }
    }

    /**
     * States of the runs still present for the workflow (UNKNOWN when they can not be read)
     */
    public List<String> remaining(Workflow workflow) {
        EntityService<Run> service = service();
        if (service == null) {
            return List.of();
        }

        try {
            return runs(workflow, service).stream().map(r -> String.valueOf(state(r))).toList();
        } catch (CoreRuntimeException e) {
            return List.of("UNKNOWN");
        }
    }

    private List<Run> runs(Workflow workflow, EntityService<Run> service) {
        //runs reference the workflow by path, with its id
        String path =
            workflow.getKind() + "://" + workflow.getProject() + "/" + workflow.getName() + ":" + workflow.getId();
        RunEntityFilter filter = new RunEntityFilter();
        filter.setWorkflow(path);

        try {
            return service.searchByProject(workflow.getProject(), filter.toSearchFilter());
        } catch (StoreException e) {
            log.error("error listing runs of workflow {}: {}", workflow.getId(), e.getMessage());
            throw new CoreRuntimeException("error listing runs of workflow " + workflow.getId() + ": " + e.getMessage());
        }
    }

    @Nullable
    private EntityService<Run> service() {
        return runService != null ? runService.getIfAvailable() : null;
    }

    private static String state(Run run) {
        return StatusFieldAccessor.with(run.getStatus()).getState();
    }
}
