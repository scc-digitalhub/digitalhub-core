/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.user;

import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.projects.Project;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Delete the projects owned by the user, with everything they contain
 */
@Component
@Order(100)
@Slf4j
public class UserProjectsFinalizer implements UserFinalizer {

    @Autowired
    private EntityService<Project> projectService;

    @Override
    public void finalize(@NotNull String user) {
        List<Project> projects;
        try {
            projects = projectService.listByUser(user);
        } catch (StoreException e) {
            throw new CoreRuntimeException("error listing projects of user " + user + ": " + e.getMessage(), e);
        }

        List<String> failed = new ArrayList<>();
        for (Project project : projects) {
            if ("DELETING".equals(StatusFieldAccessor.with(project.getStatus()).getState())) {
                continue;
            }

            try {
                log.debug("delete project {} of user {}", project.getId(), user);
                projectService.delete(project.getId());
            } catch (StoreException | RuntimeException e) {
                log.error("error deleting project {} of user {}: {}", project.getId(), user, e.getMessage());
                failed.add(project.getId());
            }
        }

        if (!failed.isEmpty()) {
            throw new CoreRuntimeException("error deleting projects " + failed);
        }
    }
}
