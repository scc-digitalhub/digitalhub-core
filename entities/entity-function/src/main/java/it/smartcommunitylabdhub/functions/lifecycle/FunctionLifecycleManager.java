/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.functions.lifecycle;

import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.core.lifecycle.BaseLifecycleManager;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.functions.service.FunctionRunsFinalizer;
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
 * Function lifecycle: delete runs the finalizers (runs, then tasks) as detached effects of DELETING, then
 * concludes once no run is left, for every caller of perform(DELETE)
 */
@Service
@Slf4j
public class FunctionLifecycleManager extends BaseLifecycleManager<Function> {

    //lazy: the finalizer depends on the run service
    private ObjectProvider<FunctionRunsFinalizer> runsFinalizer;

    @Autowired
    public void setRunsFinalizer(ObjectProvider<FunctionRunsFinalizer> runsFinalizer) {
        this.runsFinalizer = runsFinalizer;
    }

    @Override
    public <I extends Serializable, R extends Serializable> Function perform(
        @NotNull Function dto,
        @NotNull String event,
        I input,
        BiConsumer<Function, R> effect
    ) {
        BiConsumer<Function, R> callback = (function, output) -> {
            if (FunctionEvents.DELETE.name().equals(event) && FunctionState.DELETING.name().equals(state(function))) {
                conclude(function);
            }

            //if provided, execute the effect
            if (effect != null) {
                effect.accept(function, output);
            }
        };

        return super.perform(dto, event, input, callback);
    }

    private void conclude(Function function) {
        FunctionRunsFinalizer finalizer = runsFinalizer != null ? runsFinalizer.getIfAvailable() : null;
        List<String> runs = finalizer != null ? finalizer.remaining(function) : List.of();

        if (runs.contains(FunctionState.ERROR.name())) {
            log.debug("function {} has runs in error, move to error", function.getId());
            function.setStatus(MapUtils.mergeMultipleMaps(function.getStatus(), Map.of("message", "runs in error")));
            handle(function, FunctionState.ERROR.name());
        } else if (!runs.isEmpty()) {
            //runs left: run the detached delete again, later
            log.debug("function {} has {} runs left, delete again", function.getId(), runs.size());
            perform(function, FunctionEvents.DELETE.name());
        } else {
            log.debug("function {} has no runs left, complete delete", function.getId());
            handle(function, FunctionState.DELETED.name());
        }
    }
}
