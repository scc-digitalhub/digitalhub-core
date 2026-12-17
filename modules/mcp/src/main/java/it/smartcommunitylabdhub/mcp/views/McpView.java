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

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import it.smartcommunitylabdhub.mcp.tools.McpToolException;
import it.smartcommunitylabdhub.mcp.tools.ToolArgs;
import org.springframework.lang.Nullable;

/**
 * A read-only view of {@code get}: a subresource of one object returned instead of the object, mirroring the REST
 * subpath {@code /{id}/<view>} and served by the same services. Each view bounds its own output.
 */
public interface McpView {
    String name();

    /**
     * Whether the entity has this view: the component serving it is available for the entity
     */
    boolean supports(McpEntity<?> entity);

    /**
     * The view of an object, already read and checked against the project of the call. {@code sub} is the rest of
     * the view after the first slash (ex. the metric name of {@code metrics/loss}), null when absent.
     */
    Object get(McpEntity<?> entity, BaseDTO dto, @Nullable String sub, ToolArgs args) throws Exception;

    static void noSub(String view, @Nullable String sub) {
        if (sub != null) {
            throw McpToolException.invalidArgument("view " + view + " has no subpath");
        }
    }

    /**
     * A bounded positive integer argument with a default
     */
    static int bounded(ToolArgs args, String name, int defaultValue, int max) {
        Integer value = args.integer(name);
        if (value != null && value < 1) {
            throw McpToolException.invalidArgument(name + " must be positive");
        }
        return Math.min(value != null ? value : defaultValue, max);
    }
}
