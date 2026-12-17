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

package it.smartcommunitylabdhub.projects.service;

import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import it.smartcommunitylabdhub.commons.models.queries.SearchFilter;
import it.smartcommunitylabdhub.core.services.BaseEntityServiceImpl;
import it.smartcommunitylabdhub.projects.Project;
import it.smartcommunitylabdhub.projects.filters.ProjectEntityFilter;
import it.smartcommunitylabdhub.projects.persistence.ProjectEntity;
import jakarta.validation.constraints.NotNull;
import java.util.Collections;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class ProjectEntityServiceImpl extends BaseEntityServiceImpl<Project, ProjectEntity> {

    @Override
    public EntityFilter<Project> createFilter() {
        return new ProjectEntityFilter();
    }

    //projects: no caller effect, the project lifecycle manager concludes the delete itself once no
    //child is left, for every caller of perform(DELETE)
    @Override
    protected Project doDelete(@NotNull String id, @NotNull Project e) throws StoreException {
        String state = StatusFieldAccessor.with(e.getStatus()).getState();
        if (getLifecycleManager() != null && !"DELETED".equals(state)) {
            return getLifecycleManager().perform(e, "DELETE");
        }

        return super.doDelete(id, e);
    }

    @Override
    public void deleteByProject(@NotNull String project) throws StoreException {
        //nothing to do
    }

    @Override
    public List<Project> listByProject(@NotNull String project) throws StoreException {
        return Collections.emptyList();
    }

    @Override
    public Page<Project> listByProject(@NotNull String project, Pageable pageable) throws StoreException {
        return Page.empty(pageable);
    }

    @Override
    public List<Project> searchByProject(@NotNull String project, SearchFilter<Project> filter) throws StoreException {
        return Collections.emptyList();
    }

    @Override
    public Page<Project> searchByProject(@NotNull String project, SearchFilter<Project> filter, Pageable pageable)
        throws StoreException {
        return Page.empty(pageable);
    }
}
