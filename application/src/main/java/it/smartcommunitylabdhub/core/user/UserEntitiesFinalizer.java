/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.user;

import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.status.StatusDTO;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.projects.Project;
import it.smartcommunitylabdhub.tasks.Task;
import it.smartcommunitylabdhub.tasks.TaskService;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Delete the objects owned by the user in projects the user does not own (owned projects are deleted
 * as a whole), one by one through the services
 */
@Component
@Order(200)
@Slf4j
public class UserEntitiesFinalizer implements UserFinalizer {

    @Autowired
    private EntityService<Project> projectService;

    private List<EntityService<? extends BaseDTO>> entityServices = Collections.emptyList();

    private TaskService taskService;

    @Autowired(required = false)
    public void setEntityServices(List<EntityService<? extends BaseDTO>> entityServices) {
        //projects are handled by the projects finalizer
        this.entityServices = entityServices
            .stream()
            .filter(s -> s.getType() != null && !Project.class.equals(s.getType()))
            .toList();
    }

    @Autowired(required = false)
    public void setTaskService(TaskService taskService) {
        this.taskService = taskService;
    }

    @Override
    public void finalize(@NotNull String user) {
        Set<String> owned;
        try {
            owned = projectService.listByUser(user).stream().map(Project::getId).collect(Collectors.toSet());
        } catch (StoreException e) {
            throw new CoreRuntimeException("error listing projects of user " + user + ": " + e.getMessage(), e);
        }

        List<String> failed = new ArrayList<>();
        for (EntityService<? extends BaseDTO> service : entityServices) {
            List<? extends BaseDTO> items;
            try {
                items = service.listByUser(user);
            } catch (StoreException | RuntimeException e) {
                log.error("error listing {} of user {}: {}", service.getType().getSimpleName(), user, e.getMessage());
                failed.add(service.getType().getSimpleName());
                continue;
            }

            for (BaseDTO item : items) {
                if (owned.contains(item.getProject()) || isDeleting(item)) {
                    continue;
                }

                try {
                    log.debug("delete {} {} of user {}", item.getKind(), item.getId(), user);
                    service.delete(item.getId());
                } catch (StoreException | RuntimeException e) {
                    log.error("error deleting {} of user {}: {}", item.getId(), user, e.getMessage());
                    failed.add(item.getId());
                }
            }
        }

        //tasks are not entity services
        //TODO cleanup when functions and workflows remove tasks.
        if (taskService != null) {
            try {
                for (Task task : taskService.listTasksByUser(user)) {
                    if (owned.contains(task.getProject())) {
                        continue;
                    }

                    try {
                        log.debug("delete task {} of user {}", task.getId(), user);
                        taskService.deleteTask(task.getId());
                    } catch (RuntimeException e) {
                        log.error("error deleting task {} of user {}: {}", task.getId(), user, e.getMessage());
                        failed.add(task.getId());
                    }
                }
            } catch (RuntimeException e) {
                log.error("error listing tasks of user {}: {}", user, e.getMessage());
                failed.add(Task.class.getSimpleName());
            }
        }

        if (!failed.isEmpty()) {
            throw new CoreRuntimeException("error deleting " + failed);
        }
    }

    private static boolean isDeleting(BaseDTO dto) {
        return (dto instanceof StatusDTO s && "DELETING".equals(StatusFieldAccessor.with(s.getStatus()).getState()));
    }
}
