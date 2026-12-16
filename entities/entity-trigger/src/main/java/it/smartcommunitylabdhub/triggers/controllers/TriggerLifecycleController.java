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

package it.smartcommunitylabdhub.triggers.controllers;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.smartcommunitylabdhub.commons.Keys;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.core.controllers.BaseLifecycleEntityController;
import it.smartcommunitylabdhub.triggers.Trigger;
import it.smartcommunitylabdhub.triggers.lifecycle.TriggerEvent;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/-/{project}/triggers")
@PreAuthorize(
    "hasScope('api') and (hasAuthority(#project+':ROLE_USER') or hasAuthority(#project+':ROLE_ADMIN') or hasAuthority('ROLE_ADMIN'))"
)
@Validated
@Slf4j
@Tag(name = "Trigger lifecycle API", description = "Endpoints related to triggers management for project")
public class TriggerLifecycleController extends BaseLifecycleEntityController<Trigger> {

    @Operation(summary = "Execute a specific trigger")
    @PostMapping(path = "/{id}/run")
    public Trigger runTriggerById(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id
    ) throws NoSuchEntityException, StoreException {
        Trigger trigger = entityService.get(id);

        //check for project  match
        if (!trigger.getProject().equals(project)) {
            throw new IllegalArgumentException("invalid project");
        }

        // via manager
        return lifecycleManager.perform(trigger, TriggerEvent.RUN.name());
    }

    @Operation(summary = "Stop a specific trigger execution")
    @PostMapping(path = "/{id}/stop")
    public Trigger stopTriggerById(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String project,
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id
    ) throws NoSuchEntityException, StoreException {
        Trigger trigger = entityService.get(id);
        //check for project  match
        if (!trigger.getProject().equals(project)) {
            throw new IllegalArgumentException("invalid project");
        }

        // via manager
        return lifecycleManager.perform(trigger, TriggerEvent.STOP.name());
    }
}
