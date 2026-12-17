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
import it.smartcommunitylabdhub.commons.services.SchemaService;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * create(project, entity, kind, name?, spec, metadata?): a new object, as the API creates it. The caller becomes the
 * owner. Projects are read-only, secrets are not written, tasks come with their runs.
 */
@Component
public class CreateTool implements McpTool {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private static final String INPUT_SCHEMA = """
        {
          "type": "object",
          "properties": {
            "project": { "type": "string", "description": "Project" },
            "entity": { "type": "string", "description": "Entity, ex. function, run (describe lists them)" },
            "kind": { "type": "string", "description": "Kind, ex. python (describe(entity) lists them)" },
            "name": { "type": "string", "description": "Name; a new version when the name exists on versioned entities" },
            "spec": { "type": "object", "description": "Spec, as described by describe(entity, kind)" },
            "metadata": { "type": "object", "description": "Metadata, ex. description, labels" }
          },
          "required": ["project", "entity", "kind"],
          "additionalProperties": false
        }
        """;

    private final McpEntities entities;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<Validator> validator;

    public CreateTool(McpEntities entities, ObjectMapper objectMapper, ObjectProvider<Validator> validator) {
        this.entities = entities;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @Override
    public McpSchema.Tool definition(McpJsonMapper jsonMapper) {
        return McpSchema.Tool
            .builder()
            .name("create")
            .description("Create an object of a kind; call describe(entity, kind) first for the spec.")
            .inputSchema(jsonMapper, INPUT_SCHEMA)
            .annotations(McpTool.write(false, false))
            .build();
    }

    @Override
    public Object call(Map<String, Object> arguments) throws Exception {
        ToolArgs args = new ToolArgs(arguments);
        McpEntity<?> entity = Tools.entity(entities, args);
        String project = args.requiredString("project");
        ProjectAccess.require(project);

        //only registered kinds
        String kind = args.requiredString("kind");
        SchemaService<?> schemas = entities.schemas(entity.type());
        if (schemas == null || schemas.listSchemas().stream().noneMatch(s -> kind.equals(s.kind()))) {
            throw McpToolException.invalidArgument(
                "unknown kind " + kind + " for entity " + entity.name(),
                null,
                "describe(entity) lists the kinds"
            );
        }

        Map<String, Object> object = new LinkedHashMap<>();
        object.put("project", project);
        object.put("kind", kind);
        String name = args.string("name");
        if (name != null) {
            object.put("name", name);
        }
        Map<String, Object> spec = args.object("spec");
        object.put("spec", spec != null ? spec : Map.of());
        Map<String, Object> metadata = args.object("metadata");
        if (metadata != null) {
            object.put("metadata", metadata);
        }

        return objectMapper.convertValue(create(entity, object), MAP);
    }

    private <D extends BaseDTO> D create(McpEntity<D> entity, Map<String, Object> object) throws Exception {
        //mapping failures are invalid_spec, without the mapper message (McpErrors)
        D dto = objectMapper.convertValue(object, entity.type());

        //as the API validates the request body
        Validator v = validator.getIfUnique();
        if (v != null) {
            Set<ConstraintViolation<D>> violations = v.validate(dto);
            if (!violations.isEmpty()) {
                throw new ConstraintViolationException(violations);
            }
        }

        return entity.create(dto);
    }
}
