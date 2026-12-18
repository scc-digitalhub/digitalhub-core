/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.functions.service;

import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.annotations.common.EffectType;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.infrastructure.Effect;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.functions.Function;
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
 * Function finalizer: the runs of the function are its children, deleted first through their own lifecycle.
 * The function lifecycle manager concludes the delete once none is left.
 */
@Slf4j
@EffectType(stages = { "onDeleting" }, type = Function.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@Component
public class FunctionRunsFinalizer implements Effect<Function> {

    private static final String STATE_DELETING = "DELETING";

    //resolved at call time: the run service depends on the run lifecycle, which depends on functions
    private ObjectProvider<EntityService<Run>> runService;

    @Autowired
    public void setRunService(ObjectProvider<EntityService<Run>> runService) {
        this.runService = runService;
    }

    @Override
    public void process(String stage, Function function, @Nullable Serializable output) throws CoreRuntimeException {
        EntityService<Run> service = service();
        if (function == null || service == null) {
            return;
        }

        log.debug("finalize runs of function {}", function.getId());

        //request the delete of every run not already being deleted: idempotent on every pass
        List<String> failed = new ArrayList<>();
        for (Run run : runs(function, service)) {
            if (STATE_DELETING.equals(state(run))) {
                continue;
            }

            try {
                log.debug("delete run {} of function {}", run.getId(), function.getId());
                service.delete(run.getId());
            } catch (StoreException | RuntimeException e) {
                log.error("error deleting run {} of function {}: {}", run.getId(), function.getId(), e.getMessage());
                failed.add(run.getId());
            }
        }

        if (!failed.isEmpty()) {
            //the request failed: the function moves to ERROR, delete again
            throw new CoreRuntimeException("error deleting runs " + failed);
        }
    }

    /**
     * States of the runs still present for the function (UNKNOWN when they can not be read)
     */
    public List<String> remaining(Function function) {
        EntityService<Run> service = service();
        if (service == null) {
            return List.of();
        }

        try {
            return runs(function, service).stream().map(r -> String.valueOf(state(r))).toList();
        } catch (CoreRuntimeException e) {
            return List.of("UNKNOWN");
        }
    }

    private List<Run> runs(Function function, EntityService<Run> service) {
        //runs reference the function by path, with its id
        String path =
            function.getKind() + "://" + function.getProject() + "/" + function.getName() + ":" + function.getId();
        RunEntityFilter filter = new RunEntityFilter();
        filter.setFunction(path);

        try {
            return service.searchByProject(function.getProject(), filter.toSearchFilter());
        } catch (StoreException e) {
            log.error("error listing runs of function {}: {}", function.getId(), e.getMessage());
            throw new CoreRuntimeException("error listing runs of function " + function.getId() + ": " + e.getMessage());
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
