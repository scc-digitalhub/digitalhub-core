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
import it.smartcommunitylabdhub.extensions.model.ExtensibleDTO;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * update(project, entity, id, metadata?, status?, extensions?): a merge patch, as the API patches it. The spec is
 * never changed (no force): a new spec is a new object or version. A state in the status is a transition, handled by
 * the lifecycle as for the API.
 */
@Component
public class UpdateTool implements McpTool {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private static final String INPUT_SCHEMA = """
        {
          "type": "object",
          "properties": {
            "project": { "type": "string", "description": "Project" },
            "entity": { "type": "string", "description": "Entity, ex. function, run (describe lists them)" },
            "id": { "type": "string", "description": "Object id" },
            "metadata": { "type": "object", "description": "Merge patch of the metadata: null removes a field" },
            "status": { "type": "object", "description": "Merge patch of the status: null removes a field" },
            "extensions": {
              "type": "array",
              "items": { "type": "object" },
              "description": "The full list of extensions, replacing the current one: [] removes them all"
            }
          },
          "required": ["project", "entity", "id"],
          "additionalProperties": false
        }
        """;

    private final McpEntities entities;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<Validator> validator;

    public UpdateTool(McpEntities entities, ObjectMapper objectMapper, ObjectProvider<Validator> validator) {
        this.entities = entities;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @Override
    public McpSchema.Tool definition(McpJsonMapper jsonMapper) {
        return McpSchema.Tool
            .builder()
            .name("update")
            .description(
                "Patch metadata, status or extensions of one object; " +
                "the spec can not change: create a new object or version."
            )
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
        String id = args.requiredString("id");

        //read-only entities are refused before reading
        if (!entity.projectScoped()) {
            throw McpToolException.invalidArgument("entity " + entity.name() + " is read-only");
        }

        //never dropped silently: the spec is kept by the store without force
        if (arguments != null && arguments.containsKey("spec")) {
            throw McpToolException.invalidArgument(
                "spec can not change",
                null,
                "create a new object or version with the new spec"
            );
        }

        Map<String, Object> metadata = args.object("metadata");
        Map<String, Object> status = args.object("status");
        List<Map<String, Object>> extensions = args.objects("extensions");
        if (metadata.isEmpty() && status.isEmpty() && extensions == null) {
            throw McpToolException.invalidArgument("nothing to update: give metadata, status or extensions");
        }
        if (extensions != null && !ExtensibleDTO.class.isAssignableFrom(entity.type())) {
            throw McpToolException.invalidArgument("entity " + entity.name() + " has no extensions");
        }

        return objectMapper.convertValue(update(entity, project, id, metadata, status, extensions), MAP);
    }

    private <D extends BaseDTO> D update(
        McpEntity<D> entity,
        String project,
        String id,
        Map<String, Object> metadata,
        Map<String, Object> status,
        List<Map<String, Object>> extensions
    ) throws Exception {
        D current = entity.getInProject(project, id);

        //the patch names the object: identity fields as stored, never changed by the store
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("id", id);
        object.put("project", project);
        object.put("kind", current.getKind());
        object.put("name", current.getName());
        if (!metadata.isEmpty()) {
            object.put("metadata", metadata);
        }
        if (!status.isEmpty()) {
            object.put("status", status);
        }
        if (extensions != null) {
            object.put("extensions", extensions);
        }

        //mapping failures are invalid_spec, without the mapper message (McpErrors)
        D patch = objectMapper.convertValue(object, entity.type());

        //as the API validates the request body
        Validator v = validator.getIfUnique();
        if (v != null) {
            Set<ConstraintViolation<D>> violations = v.validate(patch);
            if (!violations.isEmpty()) {
                throw new ConstraintViolationException(violations);
            }
        }

        return entity.update(id, patch);
    }
}
