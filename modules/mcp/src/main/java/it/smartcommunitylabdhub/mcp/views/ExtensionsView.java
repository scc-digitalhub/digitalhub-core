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

package it.smartcommunitylabdhub.mcp.views;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.extensions.ExtensionManager;
import it.smartcommunitylabdhub.extensions.model.ExtensibleDTO;
import it.smartcommunitylabdhub.extensions.persistence.ExtensionBuilder;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import it.smartcommunitylabdhub.mcp.tools.ToolArgs;
import java.util.List;
import java.util.Map;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

/**
 * extensions: {@code /{id}/extensions}, the extensions attached to an extensible object
 */
@Component
public class ExtensionsView implements McpView {

    private final McpEntities entities;
    private final ObjectMapper objectMapper;

    public ExtensionsView(McpEntities entities, ObjectMapper objectMapper) {
        this.entities = entities;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return "extensions";
    }

    @Override
    public boolean supports(McpEntity<?> entity) {
        return ExtensibleDTO.class.isAssignableFrom(entity.type()) && entities.service(ExtensionManager.class) != null;
    }

    @Override
    public Object get(McpEntity<?> entity, BaseDTO dto, @Nullable String sub, ToolArgs args) throws Exception {
        McpView.noSub(name(), sub);
        ExtensionManager manager = entities.service(ExtensionManager.class);
        String parent = ExtensionBuilder.from(dto).getParent();
        return Map.of("items", objectMapper.convertValue(manager.listExtensionsByParent(parent), List.class));
    }
}
