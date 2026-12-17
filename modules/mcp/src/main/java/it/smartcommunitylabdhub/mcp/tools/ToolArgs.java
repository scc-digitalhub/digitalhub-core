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

package it.smartcommunitylabdhub.mcp.tools;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.springframework.lang.Nullable;
import org.springframework.util.StringUtils;

/**
 * Typed access to the arguments of a tool call: a wrong type is an invalid argument
 */
public final class ToolArgs {

    private final Map<String, Object> args;

    public ToolArgs(@Nullable Map<String, Object> args) {
        this.args = args != null ? args : Collections.emptyMap();
    }

    @Nullable
    public String string(String name) {
        Object value = args.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String s)) {
            throw McpToolException.invalidArgument(name + " must be a string");
        }
        return StringUtils.hasText(s) ? s : null;
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw McpToolException.invalidArgument(name + " is required");
        }
        return value;
    }

    @Nullable
    public Integer integer(String name) {
        Object value = args.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())) {
            throw McpToolException.invalidArgument(name + " must be an integer");
        }
        return n.intValue();
    }

    public boolean bool(String name) {
        Object value = args.get(name);
        if (value == null) {
            return false;
        }
        if (!(value instanceof Boolean b)) {
            throw McpToolException.invalidArgument(name + " must be a boolean");
        }
        return b;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> object(String name) {
        Object value = args.get(name);
        if (value == null) {
            return Collections.emptyMap();
        }
        if (!(value instanceof Map<?, ?> m)) {
            throw McpToolException.invalidArgument(name + " must be an object");
        }
        return (Map<String, Object>) m;
    }

    /**
     * A list of objects, null when missing: an empty list is a value
     */
    @Nullable
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> objects(String name) {
        Object value = args.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> l) || l.stream().anyMatch(e -> !(e instanceof Map<?, ?>))) {
            throw McpToolException.invalidArgument(name + " must be a list of objects");
        }
        return (List<Map<String, Object>>) l;
    }
}
