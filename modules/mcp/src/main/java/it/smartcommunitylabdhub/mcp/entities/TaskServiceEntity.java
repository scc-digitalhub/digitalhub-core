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

package it.smartcommunitylabdhub.mcp.entities;

import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import it.smartcommunitylabdhub.tasks.Task;
import it.smartcommunitylabdhub.tasks.TaskService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.lang.Nullable;

/**
 * Tasks: served by the task service (no entity service, tasks have no status)
 */
public class TaskServiceEntity implements McpEntity<Task> {

    private final TaskService service;

    public TaskServiceEntity(TaskService service) {
        this.service = service;
    }

    @Override
    public Class<Task> type() {
        return Task.class;
    }

    @Override
    public boolean versioned() {
        return false;
    }

    @Override
    public EntityFilter<Task> createFilter() {
        return service.createFilter();
    }

    @Override
    public Page<Task> search(
        @Nullable String project,
        @Nullable EntityFilter<Task> filter,
        boolean latest,
        Pageable pageable
    ) {
        return service.searchTasksByProject(project, pageable, filter != null ? filter.toSearchFilter() : null);
    }

    @Override
    public Task get(String id) throws NoSuchEntityException {
        return service.getTask(id);
    }

    @Override
    public Task create(Task dto) {
        //tasks are not written: run create makes the task when missing
        throw new UnsupportedOperationException("tasks are created with their runs: create the run");
    }

    @Override
    public Task update(String id, Task patch) {
        throw new UnsupportedOperationException("tasks are not updated: they follow their runs");
    }

    @Override
    @Nullable
    public Task delete(String id) {
        //tasks have no lifecycle: removed with their runs
        service.deleteTask(id);
        return null;
    }
}
