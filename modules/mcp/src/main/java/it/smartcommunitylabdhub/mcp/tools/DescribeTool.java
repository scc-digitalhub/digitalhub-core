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

import com.fasterxml.jackson.databind.JsonNode;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import it.smartcommunitylabdhub.commons.models.schemas.Schema;
import it.smartcommunitylabdhub.commons.services.SchemaService;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import it.smartcommunitylabdhub.mcp.views.McpViews;
import it.smartcommunitylabdhub.lifecycle.LifecycleManager;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

/**
 * describe(entity?, kind?): what exists and how to use it, composed from the owners of each part: entities from the
 * services, kinds and spec schemas from the schema services, filters from the entity filters, actions and states
 * from the lifecycle managers.
 */
@Component
@Slf4j
public class DescribeTool implements McpTool {

    private static final String INPUT_SCHEMA = """
        {
          "type": "object",
          "properties": {
            "entity": { "type": "string", "description": "Entity, ex. function, run. Omit to list entities" },
            "kind": { "type": "string", "description": "Kind of the entity, ex. python. Requires entity" }
          },
          "additionalProperties": false
        }
        """;

    private final McpEntities entities;
    private final McpViews views;

    public DescribeTool(McpEntities entities, McpViews views) {
        this.entities = entities;
        this.views = views;
    }

    @Override
    public McpSchema.Tool definition(McpJsonMapper jsonMapper) {
        return McpSchema.Tool
            .builder()
            .name("describe")
            .description(
                "Describe entities; with entity, its kinds, list filters and views; with entity and kind, the spec schema, " +
                "related kinds, actions and states. Call before create and perform."
            )
            .inputSchema(jsonMapper, INPUT_SCHEMA)
            .annotations(McpTool.readOnly())
            .build();
    }

    @Override
    public Object call(Map<String, Object> arguments) {
        ToolArgs args = new ToolArgs(arguments);
        String name = args.string("entity");
        String kind = args.string("kind");

        if (name == null) {
            if (kind != null) {
                throw McpToolException.invalidArgument("kind requires entity");
            }
            return Map.of("entities", entities.list().stream().map(this::entitySummary).toList());
        }

        McpEntity<?> entity = entities.find(name);
        if (entity == null) {
            throw McpToolException.invalidArgument("unknown entity " + name, null, "describe() lists the entities");
        }

        return kind == null ? describeEntity(entity) : describeKind(entity, kind);
    }

    private Map<String, Object> entitySummary(McpEntity<?> entity) {
        SchemaService<?> schemas = entities.schemas(entity.type());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("entity", entity.name());
        map.put("versioned", entity.versioned());
        map.put("actions", entities.lifecycle(entity.type()) != null);
        map.put("kinds", schemas != null ? schemas.listSchemas().size() : 0);
        return map;
    }

    private Map<String, Object> describeEntity(McpEntity<?> entity) {
        SchemaService<?> schemas = entities.schemas(entity.type());
        List<Map<String, Object>> kinds = new ArrayList<>();
        if (schemas != null) {
            schemas
                .listSchemas()
                .stream()
                .sorted((a, b) -> a.kind().compareTo(b.kind()))
                .forEach(s -> {
                    Map<String, Object> k = new LinkedHashMap<>();
                    k.put("kind", s.kind());
                    text(s.schema(), "title").ifPresent(t -> k.put("title", t));
                    text(s.schema(), "description").ifPresent(t -> k.put("description", t));
                    if (!s.of().isEmpty()) {
                        k.put("of", ofs(s.of()));
                    }
                    kinds.add(k);
                });
        }

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("entity", entity.name());
        map.put("versioned", entity.versioned());
        map.put("kinds", kinds);
        EntityFilter<?> filter = entity.createFilter();
        map.put(
            "filters",
            filter != null ? FilterBinder.allowed(filter, entity.projectScoped() ? Set.of("project") : Set.of()) : List.of()
        );
        map.put("views", views.supported(entity));
        return map;
    }

    /**
     * Title or description of a spec schema, as generated
     */
    private static Optional<String> text(@Nullable JsonNode schema, String field) {
        return Optional.ofNullable(schema).map(n -> n.get(field)).filter(JsonNode::isTextual).map(JsonNode::asText);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private Map<String, Object> describeKind(McpEntity<?> entity, String kind) {
        SchemaService<?> schemas = entities.schemas(entity.type());
        Schema schema = schemas != null
            ? schemas.listSchemas().stream().filter(s -> kind.equals(s.kind())).findFirst().orElse(null)
            : null;
        if (schema == null) {
            throw McpToolException.invalidArgument(
                "unknown kind " + kind + " for entity " + entity.name(),
                null,
                "describe(entity) lists the kinds"
            );
        }

        //kinds declaring this one as parent, in every registry
        Schema.Of self = new Schema.Of(entity.name(), kind);
        List<Map<String, String>> children = new ArrayList<>();
        entities
            .allSchemas()
            .forEach(service ->
                service
                    .listSchemas(self)
                    .forEach(s -> children.add(Map.of("entity", s.entity().toLowerCase(), "kind", s.kind())))
            );

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("entity", entity.name());
        map.put("kind", kind);
        map.put("schema", schema.schema());
        map.put("of", ofs(schema.of()));
        map.put("children", children);

        LifecycleManager manager = entities.lifecycle(entity.type());
        BaseDTO stub = manager != null ? stub(entity.type(), kind) : null;
        if (stub != null) {
            try {
                map.put("actions", manager.actions(stub));
                map.put("states", manager.states(stub));
            } catch (IllegalArgumentException | UnsupportedOperationException e) {
                //no lifecycle for this kind
                log.debug("no lifecycle for {}:{}: {}", entity.name(), kind, e.getMessage());
            }
        }

        return map;
    }

    /*
     * An empty object of the kind: actions and states are read from the definition of the kind, never from an object
     */
    @Nullable
    private static BaseDTO stub(Class<? extends BaseDTO> type, String kind) {
        try {
            BaseDTO dto = BeanUtils.instantiateClass(type);
            BeanWrapper wrapper = new BeanWrapperImpl(dto);
            if (!wrapper.isWritableProperty("kind")) {
                return null;
            }
            wrapper.setPropertyValue("kind", kind);
            return dto;
        } catch (RuntimeException e) {
            log.debug("can not build an object of {}: {}", type, e.getMessage());
            return null;
        }
    }

    private static List<Map<String, String>> ofs(Collection<Schema.Of> of) {
        return of.stream().map(o -> Map.of("entity", o.entity().toLowerCase(), "kind", o.kind())).toList();
    }
}
