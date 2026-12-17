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
import it.smartcommunitylabdhub.commons.utils.EntityUtils;
import java.util.Locale;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.lang.Nullable;

/**
 * Access to one entity type for the MCP tools, over the service owning it (entity services, task service, secret
 * service). Never repositories. Writes go through the same service calls as the API: creation as the caller (the
 * owner), everything else on behalf of the owner, as the services do.
 */
public interface McpEntity<D extends BaseDTO> {
    Class<D> type();

    /**
     * Entity name as used in keys and tool arguments (lowercase)
     */
    default String name() {
        return name(type());
    }

    boolean versioned();

    /**
     * Whether objects live in a project: every entity except projects
     */
    default boolean projectScoped() {
        return true;
    }

    /**
     * A new empty filter, or null when the entity can not be searched with filters
     */
    @Nullable
    EntityFilter<D> createFilter();

    /**
     * Search objects: in the project (or all, for entities outside projects), the latest versions only when asked
     * and the entity is versioned
     */
    Page<D> search(@Nullable String project, @Nullable EntityFilter<D> filter, boolean latest, Pageable pageable)
        throws StoreException;

    D get(String id) throws NoSuchEntityException, StoreException;

    /**
     * Latest version by name (versioned entities only)
     */
    default D getLatestByName(String project, String name) throws NoSuchEntityException, StoreException {
        throw new UnsupportedOperationException("entity " + name() + " is not versioned: use id");
    }

    /**
     * Latest version by key without id (versioned entities only)
     */
    default D getLatestByKey(String project, String key) throws NoSuchEntityException, StoreException {
        throw new UnsupportedOperationException("entity " + name() + " is not versioned: use a key with id");
    }

    /**
     * One object of the project by id: not found when it belongs to another project
     */
    default D getInProject(String project, String id) throws NoSuchEntityException, StoreException {
        D dto = get(id);
        if (dto == null || !project.equals(dto.getProject())) {
            throw new NoSuchEntityException();
        }
        return dto;
    }

    /**
     * Create an object (writable entities only)
     */
    default D create(D dto) throws Exception {
        throw new UnsupportedOperationException("entity " + name() + " is read-only");
    }

    /**
     * Merge patch of metadata, status and extensions, as the API patches it: the spec is kept (writable entities only)
     */
    default D update(String id, D patch) throws Exception {
        throw new UnsupportedOperationException("entity " + name() + " is read-only");
    }

    /**
     * Delete one object, cleaning up what it owns (writable entities only): the object while its delete goes on,
     * null when already removed
     */
    @Nullable
    default D delete(String id) throws Exception {
        throw new UnsupportedOperationException("entity " + name() + " is read-only");
    }

    static String name(Class<? extends BaseDTO> type) {
        return EntityUtils.getEntityName(type).toLowerCase(Locale.ROOT);
    }
}
