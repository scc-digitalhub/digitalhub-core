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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import it.smartcommunitylabdhub.commons.Keys;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import it.smartcommunitylabdhub.mcp.views.McpView;
import it.smartcommunitylabdhub.mcp.views.McpViews;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * get(project, entity, id | key | name, view?): one whole object. key with id is that version, without id the latest;
 * name is the latest version (versioned entities only). Latest = most recently created, not necessarily READY. With
 * a view, a read-only subresource of the object instead of the object ({@link McpViews}).
 */
@Component
public class GetTool implements McpTool {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private static final Pattern KEY = Pattern.compile(Keys.KEY_PATTERN);
    private static final Pattern KEY_NO_ID = Pattern.compile(Keys.KEY_PATTERN_NO_ID);
    //as list: one response stays within the context budget
    static final int SIZE_CAP = ListTool.SIZE_CAP;
    private static final Set<String> KEPT = Set.of("state", "message");

    private static final String INPUT_SCHEMA = """
        {
          "type": "object",
          "properties": {
            "project": { "type": "string", "description": "Project; not used with entity=project" },
            "entity": { "type": "string", "description": "Entity, ex. function, run (describe lists them)" },
            "id": { "type": "string", "description": "Object id" },
            "key": { "type": "string", "description": "store://<project>/<entity>/<kind>/<name>[:<id>], without id the latest" },
            "name": { "type": "string", "description": "Name: the latest version, versioned entities only" },
            "view": { "type": "string", "description": "A subresource instead of the object, ex. relationships, files, logs, metrics, metrics/<name> (describe(entity) lists them)" },
            "limit": { "type": "integer", "description": "files view: page size" },
            "cursor": { "type": "string", "description": "files view: next_cursor of the previous page" },
            "tail": { "type": "integer", "description": "logs view: last lines of each log; metrics/<name> view: last points" }
          },
          "required": ["entity"],
          "additionalProperties": false
        }
        """;

    private final McpEntities entities;
    private final McpViews views;
    private final ObjectMapper objectMapper;

    public GetTool(McpEntities entities, McpViews views, ObjectMapper objectMapper) {
        this.entities = entities;
        this.views = views;
        this.objectMapper = objectMapper;
    }

    @Override
    public McpSchema.Tool definition(McpJsonMapper jsonMapper) {
        return McpSchema.Tool
            .builder()
            .name("get")
            .description(
                "Get one whole object by exactly one of id, key or name (latest version); with view, a read-only " +
                "subresource of it instead."
            )
            .inputSchema(jsonMapper, INPUT_SCHEMA)
            .annotations(McpTool.readOnly())
            .build();
    }

    @Override
    public Object call(Map<String, Object> arguments) throws Exception {
        ToolArgs args = new ToolArgs(arguments);
        String name = args.requiredString("entity");
        McpEntity<?> entity = entities.find(name);
        if (entity == null) {
            throw McpToolException.invalidArgument("unknown entity " + name, null, "describe() lists the entities");
        }

        String id = args.string("id");
        String key = args.string("key");
        String objectName = args.string("name");
        if (Stream.of(id, key, objectName).filter(Objects::nonNull).count() != 1) {
            throw McpToolException.invalidArgument("exactly one of id, key, name is required");
        }

        String view = args.string("view");
        if (view == null && Stream.of("limit", "cursor", "tail").anyMatch(arguments::containsKey)) {
            throw McpToolException.invalidArgument("limit, cursor and tail require a view");
        }

        if (view == null) {
            return capped(objectMapper.convertValue(read(entity, args, id, key, objectName), MAP));
        }

        //view or view/sub (ex. metrics/loss/train)
        int slash = view.indexOf('/');
        String sub = slash > 0 && slash < view.length() - 1 ? view.substring(slash + 1) : null;
        McpView subresource = views.find(entity, slash > 0 ? view.substring(0, slash) : view);
        return subresource.get(entity, read(entity, args, id, key, objectName), sub, args);
    }

    private BaseDTO read(McpEntity<?> entity, ToolArgs args, String id, String key, String objectName)
        throws Exception {
        if (!entity.projectScoped()) {
            //projects: by id or name (the same), members only
            if (key != null) {
                throw McpToolException.invalidArgument("projects are read by id or name");
            }
            String pid = id != null ? id : objectName;
            ProjectAccess.require(pid);
            return entity.get(pid);
        }

        String project = args.requiredString("project");
        ProjectAccess.require(project);

        BaseDTO dto;
        if (id != null) {
            dto = entity.get(id);
        } else if (key != null) {
            dto = byKey(entity, project, key);
        } else {
            dto = entity.getLatestByName(project, objectName);
        }

        //never outside the project of the call
        if (dto == null || !project.equals(dto.getProject())) {
            throw new NoSuchEntityException();
        }

        return dto;
    }

    /**
     * The object within the size cap of a response: past it, the largest status fields are left out first (never
     * state and message), named in {@code truncated}. Spec and metadata are always whole.
     */
    @SuppressWarnings("unchecked")
    Map<String, Object> capped(Map<String, Object> object) throws JsonProcessingException {
        if (size(object) <= SIZE_CAP || !(object.get("status") instanceof Map<?, ?> status)) {
            return object;
        }

        Map<String, Object> trimmed = new LinkedHashMap<>((Map<String, Object>) status);
        List<Map.Entry<String, Integer>> fields = new ArrayList<>();
        for (Map.Entry<String, Object> e : trimmed.entrySet()) {
            if (!KEPT.contains(e.getKey())) {
                fields.add(Map.entry(e.getKey(), size(e.getValue())));
            }
        }
        fields.sort(Map.Entry.<String, Integer>comparingByValue().reversed());

        Map<String, Object> result = new LinkedHashMap<>(object);
        result.put("status", trimmed);
        List<String> left = new ArrayList<>();
        for (Map.Entry<String, Integer> field : fields) {
            if (size(result) <= SIZE_CAP) {
                break;
            }
            trimmed.remove(field.getKey());
            left.add("status." + field.getKey());
        }

        if (!left.isEmpty()) {
            result.put("truncated", left);
            result.put("hint", "the object is over 64 KB: the largest status fields were left out");
        }
        return result;
    }

    private int size(Object value) throws JsonProcessingException {
        return objectMapper.writeValueAsBytes(value).length;
    }

    static KeyParts parse(String key) {
        Matcher m = KEY.matcher(key);
        if (m.matches()) {
            return new KeyParts(m.group(1), m.group(2), m.group(3), m.group(4), m.group(5));
        }
        m = KEY_NO_ID.matcher(key);
        if (m.matches()) {
            return new KeyParts(m.group(1), m.group(2), m.group(3), m.group(4), null);
        }
        throw McpToolException.invalidArgument(
            "invalid key",
            null,
            "store://<project>/<entity>/<kind>/<name>[:<id>]"
        );
    }

    private static BaseDTO byKey(McpEntity<?> entity, String project, String key) throws Exception {
        KeyParts parts = parse(key);
        if (!project.equals(parts.project()) || !entity.name().equals(parts.entity())) {
            throw McpToolException.invalidArgument("key does not match project and entity");
        }

        return parts.id() != null ? entity.get(parts.id()) : entity.getLatestByKey(project, key);
    }

    record KeyParts(String project, String entity, String kind, String name, String id) {}
}
