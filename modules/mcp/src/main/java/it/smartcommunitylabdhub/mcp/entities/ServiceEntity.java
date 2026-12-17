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
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import it.smartcommunitylabdhub.commons.models.queries.SearchFilter;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.core.services.VersionableEntityService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.lang.Nullable;

/**
 * An entity served by its entity service (and versionable service, when versioned)
 */
public class ServiceEntity<D extends BaseDTO> implements McpEntity<D> {

    private final EntityService<D> service;

    @Nullable
    private final VersionableEntityService<D> versionable;

    private final boolean projectScoped;

    public ServiceEntity(
        EntityService<D> service,
        @Nullable VersionableEntityService<D> versionable,
        boolean projectScoped
    ) {
        this.service = service;
        this.versionable = versionable;
        this.projectScoped = projectScoped;
    }

    @Override
    public Class<D> type() {
        return service.getType();
    }

    @Override
    public boolean versioned() {
        return versionable != null;
    }

    @Override
    public boolean projectScoped() {
        return projectScoped;
    }

    @Override
    public EntityFilter<D> createFilter() {
        return service.createFilter();
    }

    @Override
    public Page<D> search(@Nullable String project, @Nullable EntityFilter<D> filter, boolean latest, Pageable pageable)
        throws StoreException {
        SearchFilter<D> sf = filter != null ? filter.toSearchFilter() : null;
        if (!projectScoped) {
            return service.search(sf, pageable);
        }

        return latest && versionable != null
            ? versionable.searchLatestByProject(project, sf, pageable)
            : service.searchByProject(project, sf, pageable);
    }

    @Override
    public D get(String id) throws NoSuchEntityException, StoreException {
        return service.get(id);
    }

    @Override
    public D create(D dto) throws Exception {
        writable();
        return service.create(dto);
    }

    @Override
    public D update(String id, D patch) throws Exception {
        writable();
        //merge, never force: the stored spec is kept
        return service.update(id, patch, false, true);
    }

    @Override
    @Nullable
    public D delete(String id) throws Exception {
        writable();
        return service.delete(id);
    }

    //projects are read-only
    private void writable() {
        if (!projectScoped) {
            throw new UnsupportedOperationException("entity " + name() + " is read-only");
        }
    }

    @Override
    public D getLatestByName(String project, String name) throws NoSuchEntityException, StoreException {
        if (versionable == null) {
            return McpEntity.super.getLatestByName(project, name);
        }
        return versionable.getLatestByName(project, name);
    }

    @Override
    public D getLatestByKey(String project, String key) throws NoSuchEntityException, StoreException {
        if (versionable == null) {
            return McpEntity.super.getLatestByKey(project, key);
        }
        return versionable.getLatestByKey(project, key);
    }
}
