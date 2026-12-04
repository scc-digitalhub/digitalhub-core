/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.framework.k8s.finalizers;

import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.accessors.spec.RunSpecAccessor;
import it.smartcommunitylabdhub.commons.annotations.common.EffectType;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.infrastructure.Effect;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.framework.k8s.annotations.ConditionalOnKubernetes;
import it.smartcommunitylabdhub.relationships.EntityRelationshipsService;
import it.smartcommunitylabdhub.relationships.RelationshipName;
import it.smartcommunitylabdhub.relationships.persistence.RelationshipEntity;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.RunManager;
import it.smartcommunitylabdhub.runs.lifecycle.RunEvent;
import it.smartcommunitylabdhub.runs.lifecycle.RunState;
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
import org.springframework.util.StringUtils;

/**
 * Workflow runs (Hera, KFP): what happens to a pipeline run is propagated to its step runs (runs related
 * to it by STEP_OF), which live by themselves once created.
 *
 * - deleting: request the deletion of the step runs (a failed request fails the delete: delete again);
 * - stopped or failed: stop the running step runs, fail the ones not started yet (their own cleanup removes
 *   what is partially there); best effort.
 *
 * Step runs complete what is requested on their own, with their own retries; a failure stays visible on
 * them. Nothing waits for them. Any other run: no-op.
 */
@EffectType(stages = { "onDeleting", "onStop", "onError" }, type = Run.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@Component
@ConditionalOnKubernetes
@Slf4j
public class WorkflowStepRunsEffect implements Effect<Run> {

    private static final String RUN = "run";
    private static final String STAGE_DELETING = "onDeleting";

    private EntityRelationshipsService relationshipsService;

    //resolved at call time: the run service and manager depend on the run lifecycle
    private ObjectProvider<EntityService<Run>> runService;
    private ObjectProvider<RunManager> runManager;

    @Autowired(required = false)
    public void setRelationshipsService(EntityRelationshipsService relationshipsService) {
        this.relationshipsService = relationshipsService;
    }

    @Autowired
    public void setRunService(ObjectProvider<EntityService<Run>> runService) {
        this.runService = runService;
    }

    @Autowired
    public void setRunManager(ObjectProvider<RunManager> runManager) {
        this.runManager = runManager;
    }

    @Override
    public void process(String stage, Run run, @Nullable Serializable output) throws CoreRuntimeException {
        //only runs of workflows have step runs
        if (run == null || !StringUtils.hasText(RunSpecAccessor.with(run.getSpec()).getWorkflow())) {
            return;
        }

        EntityService<Run> service = runService != null ? runService.getIfAvailable() : null;
        if (relationshipsService == null || service == null) {
            return;
        }

        if (STAGE_DELETING.equals(stage)) {
            delete(run, service);
        } else {
            halt(run, service);
        }
    }

    /**
     * Request the deletion of the step runs: a failed request fails the delete of the workflow run
     */
    private void delete(Run run, EntityService<Run> service) {
        List<String> failed = new ArrayList<>();
        for (String id : steps(run)) {
            try {
                Run step = service.find(id);
                if (step == null || RunState.DELETING.name().equals(state(step))) {
                    //gone, or already being deleted
                    continue;
                }

                log.debug("delete step run {} of workflow run {}", id, run.getId());
                service.delete(id);
            } catch (StoreException | RuntimeException e) {
                log.error("error deleting step run {} of workflow run {}: {}", id, run.getId(), e.getMessage());
                failed.add(id);
            }
        }

        if (!failed.isEmpty()) {
            //the request failed: the workflow run moves to ERROR, delete again
            throw new CoreRuntimeException("error deleting step runs " + failed);
        }
    }

    /**
     * Stop the running step runs, fail the ones not started yet: best effort
     */
    private void halt(Run run, EntityService<Run> service) {
        RunManager manager = runManager != null ? runManager.getIfAvailable() : null;
        if (manager == null) {
            return;
        }

        for (String id : steps(run)) {
            try {
                Run step = service.find(id);
                if (step == null) {
                    continue;
                }

                String state = state(step);
                if (RunState.RUNNING.name().equals(state)) {
                    log.debug("stop step run {} of workflow run {}", id, run.getId());
                    manager.perform(step, RunEvent.STOP.name());
                } else if (RunState.READY.name().equals(state) || RunState.PENDING.name().equals(state)) {
                    log.debug("fail step run {} of workflow run {}", id, run.getId());
                    manager.perform(step, RunEvent.ERROR.name());
                }
            } catch (StoreException | RuntimeException e) {
                //moved meanwhile, or not allowed: the step run keeps its own state
                log.warn("unable to halt step run {} of workflow run {}: {}", id, run.getId(), e.getMessage());
            }
        }
    }

    /**
     * Ids of the step runs of the run: sources of STEP_OF relationships whose destination is the run
     */
    private List<String> steps(Run run) {
        try {
            return relationshipsService
                .listByEntity(run.getProject(), RUN, run.getId())
                .stream()
                .filter(r -> RelationshipName.STEP_OF == r.getRelationship())
                .filter(r -> run.getId().equals(r.getDestId()))
                .map(RelationshipEntity::getSourceId)
                .distinct()
                .toList();
        } catch (StoreException e) {
            throw new CoreRuntimeException("error listing step runs of " + run.getId() + ": " + e.getMessage(), e);
        }
    }

    private static String state(Run run) {
        return StatusFieldAccessor.with(run.getStatus()).getState();
    }
}
