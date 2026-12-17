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
import it.smartcommunitylabdhub.commons.models.secret.Secret;
import it.smartcommunitylabdhub.commons.services.SecretService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.lang.Nullable;

/**
 * Secrets: served by the secret service, metadata only (values are never read here), listed without filters
 */
public class SecretServiceEntity implements McpEntity<Secret> {

    private final SecretService service;

    public SecretServiceEntity(SecretService service) {
        this.service = service;
    }

    @Override
    public Class<Secret> type() {
        return Secret.class;
    }

    @Override
    public boolean versioned() {
        return false;
    }

    @Override
    @Nullable
    public EntityFilter<Secret> createFilter() {
        return null;
    }

    @Override
    public Page<Secret> search(
        @Nullable String project,
        @Nullable EntityFilter<Secret> filter,
        boolean latest,
        Pageable pageable
    ) {
        return service.listSecretsByProject(project, pageable);
    }

    @Override
    public Secret get(String id) throws NoSuchEntityException {
        return service.getSecret(id);
    }
}
