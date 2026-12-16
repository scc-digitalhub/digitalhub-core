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

package it.smartcommunitylabdhub.core.controllers;

import io.swagger.v3.oas.annotations.Operation;
import it.smartcommunitylabdhub.commons.Keys;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.models.actions.ActionInfo;
import it.smartcommunitylabdhub.commons.models.actions.StateInfo;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.status.StatusDTO;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.fsm.exceptions.InvalidTransitionException;
import it.smartcommunitylabdhub.lifecycle.LifecycleManager;
import jakarta.annotation.Nullable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@Slf4j
@PreAuthorize(Keys.CONCRETE_CLASS_RULE)
public abstract class BaseLifecycleEntityController<D extends BaseDTO & StatusDTO> {

    public static final int DEFAULT_PAGE_SIZE = 25;

    protected EntityService<D> entityService;
    protected LifecycleManager<D> lifecycleManager;

    @Autowired
    public void setEntityService(EntityService<D> entityService) {
        this.entityService = entityService;
    }

    @Autowired
    public void setLifecycleManager(LifecycleManager<D> lifecycleManager) {
        this.lifecycleManager = lifecycleManager;
    }

    /*
     * Actions
     */
    @Operation(
        summary = "List the actions supported on a specific dto",
        description = "Return the actions callers can perform on the dto, each with the states it is available " +
        "from (empty for any state), the schema of its input when it takes one and the entity of its result. " +
        "The list depends on the kind, not on the current state: compare the states with the state of the dto."
    )
    @GetMapping(path = "/{id}/actions")
    public List<ActionInfo> actions(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id
    ) throws NoSuchEntityException, StoreException {
        D dto = entityService.get(id);

        //check for project  match
        if (!dto.getProject().equals(project)) {
            throw new IllegalArgumentException("invalid project");
        }

        return lifecycleManager.actions(dto);
    }

    /*
     * States
     */
    @Operation(
        summary = "List the states a specific dto can take",
        description = "Return the states of the lifecycle of the dto, each with its properties: transient when " +
        "core leaves the state on its own (the object is still progressing). " +
        "The list depends on the kind, not on the current state: compare it with the state of the dto."
    )
    @GetMapping(path = "/{id}/states")
    public List<StateInfo> states(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id
    ) throws NoSuchEntityException, StoreException {
        D dto = entityService.get(id);

        //check for project  match
        if (!dto.getProject().equals(project)) {
            throw new IllegalArgumentException("invalid project");
        }

        return lifecycleManager.states(dto);
    }

    @Operation(
        summary = "Perform action on a specific dto",
        description = "Perform an action with an optional payload as input. " +
        "Actions on the dto itself return the dto, other actions return what they produce (ex. a run): " +
        "the caller must know the result type of the action."
    )
    @PostMapping(path = "/{id}/{action}")
    public BaseDTO perform(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String action,
        @RequestBody(required = false) @Nullable Map<String, Serializable> payload
    ) throws NoSuchEntityException, StoreException {
        D dto = entityService.get(id);

        //check for project  match
        if (!dto.getProject().equals(project)) {
            throw new IllegalArgumentException("invalid project");
        }

        //only supported actions: whether the action is valid in the current state is up to the lifecycle
        String name = action.toUpperCase();
        if (lifecycleManager.actions(dto).stream().noneMatch(a -> a.name().equals(name))) {
            throw new InvalidTransitionException(null, null, "Action " + name + " not supported for " + dto.getKind());
        }

        //an empty payload is no input
        HashMap<String, Serializable> input = payload != null && !payload.isEmpty() ? new HashMap<>(payload) : null;

        // via manager
        return lifecycleManager.perform(dto, name, input);
    }
}
