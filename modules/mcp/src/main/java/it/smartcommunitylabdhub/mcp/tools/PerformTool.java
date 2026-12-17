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
import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.models.actions.ActionInfo;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.status.StatusDTO;
import it.smartcommunitylabdhub.fsm.exceptions.InvalidTransitionException;
import it.smartcommunitylabdhub.lifecycle.LifecycleManager;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import java.io.Serializable;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * perform(project, entity, id, action, input?): one of the actions of the kind of the object, as the API performs
 * it ({@code POST /{id}/{action}}). The result is the object, or what the action produces (ex. a run); a failure
 * during the action leaves the object in ERROR, returned as a normal result.
 */
@Component
public class PerformTool implements McpTool {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private static final TypeReference<HashMap<String, Serializable>> INPUT = new TypeReference<>() {};

    private static final String INPUT_SCHEMA = """
        {
          "type": "object",
          "properties": {
            "project": { "type": "string", "description": "Project" },
            "entity": { "type": "string", "description": "Entity, ex. function, run (describe lists them)" },
            "id": { "type": "string", "description": "Object id" },
            "action": { "type": "string", "description": "Action, ex. run, stop (describe(entity, kind) lists them with their states)" },
            "input": { "type": "object", "description": "Input of the action, when it takes one (describe(entity, kind))" }
          },
          "required": ["project", "entity", "id", "action"],
          "additionalProperties": false
        }
        """;

    private final McpEntities entities;
    private final ObjectMapper objectMapper;

    public PerformTool(McpEntities entities, ObjectMapper objectMapper) {
        this.entities = entities;
        this.objectMapper = objectMapper;
    }

    @Override
    public McpSchema.Tool definition(McpJsonMapper jsonMapper) {
        return McpSchema.Tool
            .builder()
            .name("perform")
            .description(
                "Perform an action on an object, the only way to change its state; call describe(entity, kind) first."
            )
            .inputSchema(jsonMapper, INPUT_SCHEMA)
            .annotations(McpTool.write(true, false))
            .build();
    }

    @Override
    public Object call(Map<String, Object> arguments) throws Exception {
        ToolArgs args = new ToolArgs(arguments);
        McpEntity<?> entity = Tools.entity(entities, args);
        String project = args.requiredString("project");
        ProjectAccess.require(project);
        String id = args.requiredString("id");
        String action = args.requiredString("action").toUpperCase(Locale.ROOT);
        Map<String, Object> input = args.object("input");

        if (!entity.projectScoped()) {
            throw McpToolException.invalidArgument("entity " + entity.name() + " is read-only");
        }

        @SuppressWarnings("rawtypes")
        LifecycleManager lifecycle = entities.lifecycle(entity.type());
        if (lifecycle == null) {
            throw McpToolException.invalidArgument("entity " + entity.name() + " has no actions");
        }

        BaseDTO dto = entity.getInProject(project, id);
        return objectMapper.convertValue(perform(lifecycle, dto, action, input), MAP);
    }

    @SuppressWarnings("unchecked")
    private BaseDTO perform(
        @SuppressWarnings("rawtypes") LifecycleManager lifecycle,
        BaseDTO dto,
        String action,
        Map<String, Object> input
    ) {
        //only the actions of the kind: whether one is valid in the current state is up to the lifecycle
        List<ActionInfo> actions = lifecycle.actions(dto);
        if (actions.stream().noneMatch(a -> a.name().equals(action))) {
            throw McpToolException.invalidArgument(
                "action " + action + " not supported for " + dto.getKind(),
                null,
                "actions: " + String.join(", ", actions.stream().map(ActionInfo::name).toList())
            );
        }

        //an empty input is no input
        HashMap<String, Serializable> payload = input != null && !input.isEmpty()
            ? objectMapper.convertValue(input, INPUT)
            : null;

        try {
            return payload != null ? lifecycle.perform(dto, action, payload) : lifecycle.perform(dto, action);
        } catch (InvalidTransitionException e) {
            //nothing written: tell what the object can do now
            String state = dto instanceof StatusDTO s ? StatusFieldAccessor.with(s.getStatus()).getState() : null;
            List<String> available = actions
                .stream()
                .filter(a -> a.states().isEmpty() || (state != null && a.states().contains(state)))
                .map(ActionInfo::name)
                .toList();
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("state", state);
            details.put("actions", available);
            throw new McpToolException(
                McpToolException.INVALID_TRANSITION,
                "action " + action + " not allowed in state " + state,
                details,
                available.isEmpty() ? null : "perform one of the actions"
            );
        }
    }
}
