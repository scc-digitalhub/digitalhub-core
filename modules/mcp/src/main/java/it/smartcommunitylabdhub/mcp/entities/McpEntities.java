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

package it.smartcommunitylabdhub.mcp.entities;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.commons.services.SchemaService;
import it.smartcommunitylabdhub.commons.services.SecretService;
import it.smartcommunitylabdhub.core.services.VersionableEntityService;
import it.smartcommunitylabdhub.lifecycle.LifecycleManager;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.tasks.TaskService;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.ResolvableType;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

/**
 * The entities reachable through MCP, discovered from the services owning them: every entity service, plus tasks
 * (task service) and secrets (secret service). Built at the first use, after the context is ready. Schemas and
 * lifecycle managers are looked up per entity type.
 */
@Component
@Slf4j
public class McpEntities {

    public static final String PROJECT = "project";

    //deferred for phase 1 (docs/mcp-plan.md, excluded): extensions are not exposed as entities
    private static final Set<String> EXCLUDED = Set.of("extension", "extensiondefinition");

    private final ListableBeanFactory beanFactory;

    private volatile Map<String, McpEntity<?>> entities;

    public McpEntities(ListableBeanFactory beanFactory) {
        this.beanFactory = beanFactory;
    }

    public Collection<McpEntity<?>> list() {
        return entities().values();
    }

    @Nullable
    public McpEntity<?> find(@Nullable String name) {
        return name != null ? entities().get(name.toLowerCase()) : null;
    }

    @Nullable
    @SuppressWarnings("unchecked")
    public <D extends BaseDTO> SchemaService<D> schemas(Class<D> type) {
        return (SchemaService<D>) beanFactory
            .getBeanProvider(ResolvableType.forClassWithGenerics(SchemaService.class, type))
            .getIfUnique();
    }

    @SuppressWarnings("unchecked")
    public List<SchemaService<?>> allSchemas() {
        return beanFactory
            .getBeanProvider(SchemaService.class)
            .orderedStream()
            .<SchemaService<?>>map(s -> (SchemaService<?>) s)
            .toList();
    }

    @Nullable
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public LifecycleManager lifecycle(Class<? extends BaseDTO> type) {
        return (LifecycleManager) beanFactory
            .getBeanProvider(ResolvableType.forClassWithGenerics(LifecycleManager.class, type))
            .getIfUnique();
    }

    /**
     * The unique bean of a service generic on the entity type (ex. {@code MetricsService<Run>}), or null
     */
    @Nullable
    @SuppressWarnings("unchecked")
    public <S> S service(Class<S> raw, Class<? extends BaseDTO> type) {
        return (S) beanFactory.getBeanProvider(ResolvableType.forClassWithGenerics(raw, type)).getIfUnique();
    }

    /**
     * The unique bean of a service, or null when the component is not available
     */
    @Nullable
    public <S> S service(Class<S> type) {
        return beanFactory.getBeanProvider(type).getIfUnique();
    }

    private Map<String, McpEntity<?>> entities() {
        Map<String, McpEntity<?>> map = entities;
        if (map == null) {
            synchronized (this) {
                map = entities;
                if (map == null) {
                    map = build();
                    entities = map;
                }
            }
        }
        return map;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private Map<String, McpEntity<?>> build() {
        Map<String, McpEntity<?>> map = new TreeMap<>();

        ObjectProvider<EntityService> services = beanFactory.getBeanProvider(EntityService.class);
        services
            .orderedStream()
            .forEach(service -> {
                Class<? extends BaseDTO> type = service.getType();
                String name = McpEntity.name(type);
                if (EXCLUDED.contains(name)) {
                    return;
                }

                VersionableEntityService versionable = (VersionableEntityService) beanFactory
                    .getBeanProvider(ResolvableType.forClassWithGenerics(VersionableEntityService.class, type))
                    .getIfUnique();

                //runs: managed runs are built and run at create, as the API does
                LifecycleManager runs = Run.class.equals(type) ? lifecycle(Run.class) : null;
                if (runs != null) {
                    add(map, new RunServiceEntity(service, runs));
                    return;
                }

                add(map, new ServiceEntity(service, versionable, !PROJECT.equals(name)));
            });

        TaskService tasks = beanFactory.getBeanProvider(TaskService.class).getIfUnique();
        if (tasks != null) {
            add(map, new TaskServiceEntity(tasks));
        }

        SecretService secrets = beanFactory.getBeanProvider(SecretService.class).getIfUnique();
        if (secrets != null) {
            add(map, new SecretServiceEntity(secrets));
        }

        log.debug("mcp entities: {}", map.keySet());
        return Collections.unmodifiableMap(map);
    }

    private static void add(Map<String, McpEntity<?>> map, McpEntity<?> entity) {
        if (map.putIfAbsent(entity.name(), entity) != null) {
            throw new IllegalStateException("duplicated mcp entity " + entity.name());
        }
    }
}
