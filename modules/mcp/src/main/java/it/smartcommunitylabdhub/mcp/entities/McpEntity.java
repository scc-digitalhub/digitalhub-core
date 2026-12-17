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
 * Read access to one entity type for the MCP tools, over the service owning it (entity services, task service,
 * secret service). Never repositories.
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

    static String name(Class<? extends BaseDTO> type) {
        return EntityUtils.getEntityName(type).toLowerCase(Locale.ROOT);
    }
}
