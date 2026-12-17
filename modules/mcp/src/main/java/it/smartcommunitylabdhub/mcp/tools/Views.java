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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.lang.Nullable;

/**
 * Shapes of objects in tool results, on their JSON form (as the API serializes them)
 */
public final class Views {

    private static final List<String> SUMMARY = List.of("id", "key", "name", "kind", "project");
    private static final List<String> SUMMARY_METADATA = List.of("created", "updated", "labels");
    private static final List<String> SUMMARY_STATUS = List.of("state", "message");

    private Views() {}

    /**
     * The generic summary of an object, the same fields for every entity
     */
    public static Map<String, Object> summary(Map<String, Object> object) {
        Map<String, Object> map = new LinkedHashMap<>();
        SUMMARY.forEach(f -> put(map, f, object.get(f)));

        Map<String, Object> metadata = pick(object.get("metadata"), SUMMARY_METADATA);
        if (!metadata.isEmpty()) {
            map.put("metadata", metadata);
        }
        Map<String, Object> status = pick(object.get("status"), SUMMARY_STATUS);
        if (!status.isEmpty()) {
            map.put("status", status);
        }

        return map;
    }

    /**
     * A project seen by a non member: no spec, no status (as the API does)
     */
    public static Map<String, Object> redactedProject(Map<String, Object> object) {
        Map<String, Object> map = new LinkedHashMap<>();
        List.of("id", "name", "kind", "user", "metadata").forEach(f -> put(map, f, object.get(f)));
        return map;
    }

    private static Map<String, Object> pick(@Nullable Object source, List<String> fields) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (source instanceof Map<?, ?> m) {
            fields.forEach(f -> put(map, f, m.get(f)));
        }
        return map;
    }

    private static void put(Map<String, Object> map, String key, @Nullable Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}
