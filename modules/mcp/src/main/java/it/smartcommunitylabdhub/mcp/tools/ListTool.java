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

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import jakarta.validation.Validator;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

/**
 * list(project, entity, filters?, versions?, full?, limit?, cursor?): objects of an entity in a project, summaries
 * by default, newest first, with an opaque cursor. Projects: list(entity=project), open to every user; non members
 * get each project without spec and status.
 */
@Component
public class ListTool implements McpTool {

    public static final int SUMMARY_LIMIT = 25;
    public static final int SUMMARY_MAX = 100;
    public static final int FULL_LIMIT = 10;
    public static final int FULL_MAX = 20;
    public static final int SIZE_CAP = 64 * 1024;

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private static final Sort SORT = Sort.by(Sort.Direction.DESC, "created");

    private static final String INPUT_SCHEMA = """
        {
          "type": "object",
          "properties": {
            "project": { "type": "string", "description": "Project; not used with entity=project" },
            "entity": { "type": "string", "description": "Entity, ex. function, run (describe lists them)" },
            "filters": {
              "type": "object",
              "description": "Field values by name, as listed by describe(entity), ex. kind, name, state"
            },
            "versions": { "type": "string", "enum": ["latest", "all"], "description": "Versioned entities: latest (default) or all" },
            "full": { "type": "boolean", "description": "Whole objects instead of summaries" },
            "limit": { "type": "integer", "minimum": 1, "description": "Max items: 25 (max 100), full 10 (max 20)" },
            "cursor": { "type": "string", "description": "next_cursor of the previous page, same arguments" }
          },
          "required": ["entity"],
          "additionalProperties": false
        }
        """;

    private final McpEntities entities;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<Validator> validator;

    public ListTool(McpEntities entities, ObjectMapper objectMapper, ObjectProvider<Validator> validator) {
        this.entities = entities;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @Override
    public McpSchema.Tool definition(McpJsonMapper jsonMapper) {
        return McpSchema.Tool
            .builder()
            .name("list")
            .description(
                "List objects of an entity in a project, newest first: summaries, or whole objects with full. " +
                "Follow next_cursor for more."
            )
            .inputSchema(jsonMapper, INPUT_SCHEMA)
            .annotations(McpTool.readOnly())
            .build();
    }

    @Override
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public Object call(Map<String, Object> arguments) throws Exception {
        ToolArgs args = new ToolArgs(arguments);
        String name = args.requiredString("entity");
        McpEntity entity = entities.find(name);
        if (entity == null) {
            throw McpToolException.invalidArgument("unknown entity " + name, null, "describe() lists the entities");
        }

        String project = null;
        if (entity.projectScoped()) {
            project = args.requiredString("project");
            ProjectAccess.require(project);
        }

        //filters: the entity filter, set as the api does
        Map<String, Object> filters = args.object("filters");
        EntityFilter filter = null;
        if (!filters.isEmpty()) {
            filter = entity.createFilter();
            if (filter == null) {
                throw McpToolException.invalidArgument("entity " + entity.name() + " has no filters");
            }
            Validator v = validator.getIfUnique();
            FilterBinder.bind(
                filter,
                filters,
                entity.projectScoped() ? Set.of("project") : Set.of(),
                v != null ? new SpringValidatorAdapter(v) : null
            );
        }

        String versions = args.string("versions");
        if (versions != null && !"latest".equals(versions) && !"all".equals(versions)) {
            throw McpToolException.invalidArgument("versions must be latest or all");
        }
        boolean latest = !"all".equals(versions);
        boolean full = args.bool("full");

        Integer requested = args.integer("limit");
        if (requested != null && requested < 1) {
            throw McpToolException.invalidArgument("limit must be positive");
        }
        int limit = Math.min(
            requested != null ? requested : (full ? FULL_LIMIT : SUMMARY_LIMIT),
            full ? FULL_MAX : SUMMARY_MAX
        );

        //the cursor continues the same request only
        String request = Cursor.digest(
            String.join("|", entity.name(), String.valueOf(project), String.valueOf(latest), String.valueOf(full)) +
            "|" +
            new TreeMap<>(filters)
        );
        long offset = 0;
        String cursor = args.string("cursor");
        if (cursor != null) {
            Cursor c = Cursor.decode(cursor, request);
            offset = c.offset();
            limit = c.limit();
        }

        Page<? extends BaseDTO> page = entity.search(project, filter, latest, new OffsetPageable(offset, limit, SORT));

        List<Map<String, Object>> items = new ArrayList<>();
        int size = 0;
        for (BaseDTO dto : page.getContent()) {
            Map<String, Object> item = view(entity, dto, full);
            int length = objectMapper.writeValueAsString(item).getBytes(StandardCharsets.UTF_8).length;
            //past the size cap stop early: the cursor continues from here
            if (!items.isEmpty() && size + length > SIZE_CAP) {
                break;
            }
            items.add(item);
            size += length;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("total", page.getTotalElements());
        long next = offset + items.size();
        if (next < page.getTotalElements() && !items.isEmpty()) {
            result.put("next_cursor", new Cursor(next, limit, request).encode());
        }
        return result;
    }

    private Map<String, Object> view(McpEntity<?> entity, BaseDTO dto, boolean full) {
        Map<String, Object> map = objectMapper.convertValue(dto, MAP);
        if (!entity.projectScoped() && !ProjectAccess.isMember(dto.getId())) {
            map = Views.redactedProject(map);
        }
        return full ? map : Views.summary(map);
    }
}
