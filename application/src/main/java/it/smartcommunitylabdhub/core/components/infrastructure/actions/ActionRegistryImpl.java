/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.components.infrastructure.actions;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.victools.jsonschema.generator.SchemaGenerator;
import it.smartcommunitylabdhub.commons.annotations.common.ActionType;
import it.smartcommunitylabdhub.commons.infrastructure.Action;
import it.smartcommunitylabdhub.commons.infrastructure.ActionRegistry;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.utils.SchemaUtils;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ResolvableType;
import org.springframework.core.ResolvableTypeProvider;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.util.Assert;

/**
 * Registry of the LOGICAL actions of a type, built once all the singletons are available.
 * Two actions declared for the same name and kind (or both for any kind) fail the startup.
 */
@Slf4j
public class ActionRegistryImpl<D extends BaseDTO>
    implements ActionRegistry<D>, SmartInitializingSingleton, ResolvableTypeProvider {

    //key for actions serving any kind
    private static final String ANY = "";

    protected final Class<D> typeClass;

    private final ApplicationContext applicationContext;

    // action -> kind (ANY for any kind) -> definition
    // immutable map assigned once after the singletons are instantiated
    private Map<String, Map<String, ActionDefinition<D>>> actions = Map.of();

    public ActionRegistryImpl(ApplicationContext applicationContext, Class<D> typeClass) {
        Assert.notNull(applicationContext, "application context is required");
        Assert.notNull(typeClass, "type class is required");

        this.applicationContext = applicationContext;
        this.typeClass = typeClass;
    }

    @Override
    public ResolvableType getResolvableType() {
        return ResolvableType.forClassWithGenerics(ActionRegistryImpl.class, typeClass);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void afterSingletonsInstantiated() {
        Map<String, Map<String, ActionDefinition<D>>> staging = new HashMap<>();
        SchemaGenerator generator = SchemaUtils.generator();

        applicationContext
            .getBeansWithAnnotation(ActionType.class)
            .forEach((name, bean) -> {
                Class<?> target = AopUtils.getTargetClass(bean);
                ActionType annotation = AnnotationUtils.findAnnotation(target, ActionType.class);
                if (annotation == null || annotation.type() != typeClass) {
                    return;
                }

                if (!(bean instanceof Action)) {
                    throw new IllegalStateException("bean " + name + " declares @ActionType but is not an Action");
                }

                //input type from the generics of the implementing class (subclass trick)
                Class<?> inputType = ResolvableType.forClass(target)
                    .as(Action.class)
                    .getGeneric(1)
                    .resolve(Serializable.class);
                //output type as well
                Class<? extends BaseDTO> outputType = (Class<? extends BaseDTO>) ResolvableType.forClass(target)
                    .as(Action.class)
                    .getGeneric(2)
                    .resolve(BaseDTO.class);
                //schema of the input, generated once at registration
                JsonNode inputSchema = inputType != Serializable.class ? generator.generateSchema(inputType) : null;
                Set<String> states = Set.of(annotation.states());
                String[] kinds = annotation.kinds().length > 0 ? annotation.kinds() : new String[] { ANY };

                for (String action : annotation.actions()) {
                    ActionDefinition<D> definition = new ActionDefinition<>(
                        action,
                        (Action<D, ?, ?>) bean,
                        states,
                        inputType,
                        inputSchema,
                        outputType
                    );
                    Map<String, ActionDefinition<D>> byKind = staging.computeIfAbsent(action, k -> new HashMap<>());
                    for (String kind : kinds) {
                        ActionDefinition<D> previous = byKind.putIfAbsent(kind, definition);
                        if (previous != null && previous.action() != bean) {
                            throw new IllegalStateException(
                                "duplicated action " +
                                action +
                                " for " +
                                typeClass.getSimpleName() +
                                (ANY.equals(kind) ? "" : " kind " + kind) +
                                ": " +
                                name
                            );
                        }
                    }

                    log.debug("registered action {} for {} as {}", action, typeClass.getSimpleName(), name);
                }
            });

        Map<String, Map<String, ActionDefinition<D>>> built = new HashMap<>();
        staging.forEach((action, byKind) -> built.put(action, Map.copyOf(byKind)));
        actions = Map.copyOf(built);
    }

    @Override
    public @Nullable ActionDefinition<D> getAction(@NotNull String action, @Nullable String kind) {
        Map<String, ActionDefinition<D>> byKind = actions.get(action);
        if (byKind == null) {
            return null;
        }

        //kind specific wins over any kind
        ActionDefinition<D> definition = kind != null ? byKind.get(kind) : null;
        return definition != null ? definition : byKind.get(ANY);
    }

    @Override
    public List<ActionDefinition<D>> getActions(@Nullable String kind) {
        return actions
            .keySet()
            .stream()
            .sorted()
            .map(action -> getAction(action, kind))
            .filter(Objects::nonNull)
            .toList();
    }
}
