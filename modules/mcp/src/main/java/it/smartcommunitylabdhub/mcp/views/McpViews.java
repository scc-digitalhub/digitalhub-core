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

import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import it.smartcommunitylabdhub.mcp.tools.McpToolException;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The views of {@code get}, per entity
 */
@Component
public class McpViews {

    private final List<McpView> views;

    public McpViews(List<McpView> views) {
        this.views = views;
    }

    public List<String> supported(McpEntity<?> entity) {
        return views.stream().filter(v -> v.supports(entity)).map(McpView::name).sorted().toList();
    }

    public McpView find(McpEntity<?> entity, String name) {
        return views
            .stream()
            .filter(v -> v.name().equals(name) && v.supports(entity))
            .findFirst()
            .orElseThrow(() -> {
                List<String> valid = supported(entity);
                return McpToolException.invalidArgument(
                    "unsupported view " + name + " for entity " + entity.name(),
                    null,
                    valid.isEmpty() ? "entity " + entity.name() + " has no views" : "views: " + String.join(", ", valid)
                );
            });
    }
}
