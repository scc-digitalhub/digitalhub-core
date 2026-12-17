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
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * delete(project, entity, id): one object by id, as the API deletes it, cleaning up what it owns. Never all versions
 * by name.
 */
@Component
public class DeleteTool implements McpTool {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private static final String INPUT_SCHEMA = """
        {
          "type": "object",
          "properties": {
            "project": { "type": "string", "description": "Project" },
            "entity": { "type": "string", "description": "Entity, ex. function, run (describe lists them)" },
            "id": { "type": "string", "description": "Object id: one version only" }
          },
          "required": ["project", "entity", "id"],
          "additionalProperties": false
        }
        """;

    private final McpEntities entities;
    private final ObjectMapper objectMapper;

    public DeleteTool(McpEntities entities, ObjectMapper objectMapper) {
        this.entities = entities;
        this.objectMapper = objectMapper;
    }

    @Override
    public McpSchema.Tool definition(McpJsonMapper jsonMapper) {
        return McpSchema.Tool
            .builder()
            .name("delete")
            .description("Delete one object by id with what it owns (files, runs...); the delete may go on after the call.")
            .inputSchema(jsonMapper, INPUT_SCHEMA)
            .annotations(McpTool.write(true, true))
            .build();
    }

    @Override
    public Object call(Map<String, Object> arguments) throws Exception {
        ToolArgs args = new ToolArgs(arguments);
        McpEntity<?> entity = Tools.entity(entities, args);
        String project = args.requiredString("project");
        ProjectAccess.require(project);
        String id = args.requiredString("id");

        //read-only entities are refused before reading
        if (!entity.projectScoped()) {
            throw McpToolException.invalidArgument("entity " + entity.name() + " is read-only");
        }

        entity.getInProject(project, id);
        BaseDTO dto = entity.delete(id);
        if (dto != null) {
            //still deleting: the object shows the progress (DELETING, ERROR)
            return objectMapper.convertValue(dto, MAP);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("deleted", true);
        return result;
    }
}
