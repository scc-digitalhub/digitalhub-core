/**
 * Copyright 2025 the original author or authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package it.smartcommunitylabdhub.lifecycle;

import it.smartcommunitylabdhub.commons.annotations.common.LifecycleManagerType;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.models.actions.ActionInfo;
import it.smartcommunitylabdhub.commons.models.actions.StateInfo;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.specs.SpecDTO;
import it.smartcommunitylabdhub.commons.models.status.StatusDTO;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ResolvableType;
import org.springframework.util.Assert;

/**
 * Lifecycle manager routing every operation to the manager of the entity kind.
 * Managers are identified by {@code @LifecycleManagerType(type, kinds)}, declared on the manager class or on the
 * {@code @Bean} method building it. A manager for specific kinds wins over a manager for any kind (empty kinds).
 */
@Slf4j
public class KindAwareLifecycleManager<D extends BaseDTO & SpecDTO & StatusDTO> implements LifecycleManager<D> {

    protected Map<String, LifecycleManager<D>> managers;

    //manager for any kind, if declared
    protected LifecycleManager<D> fallback;

    public KindAwareLifecycleManager() {
        this.managers = new HashMap<>();
    }

    public KindAwareLifecycleManager(Map<String, LifecycleManager<D>> managers) {
        Assert.notEmpty(managers, "lifecycle managers are required");
        this.managers = managers;
    }

    /**
     * Build and seal the managers by kind. Bean names are only the handle to read the annotation, on the bean
     * class or on the factory method.
     */
    @Autowired(required = false)
    public void setManagers(Map<String, LifecycleManager<D>> beans, ListableBeanFactory beanFactory) {
        //entity type bound by the subclass, if any
        Class<?> entity = ResolvableType.forClass(getClass()).as(KindAwareLifecycleManager.class).getGeneric(0).resolve();

        Map<String, LifecycleManager<D>> map = new HashMap<>();
        for (Map.Entry<String, LifecycleManager<D>> e : beans.entrySet()) {
            String name = e.getKey();
            LifecycleManagerType type = beanFactory.findAnnotationOnBean(name, LifecycleManagerType.class);
            if (type == null || (entity != null && !entity.equals(type.type()))) {
                throw new IllegalStateException(
                    "lifecycle manager " + name + " requires @LifecycleManagerType for " + String.valueOf(entity)
                );
            }

            if (type.kinds().length == 0) {
                if (fallback != null) {
                    throw new IllegalStateException("more than one lifecycle manager for any kind: " + name);
                }
                fallback = e.getValue();
                continue;
            }

            for (String kind : type.kinds()) {
                if (map.putIfAbsent(kind, e.getValue()) != null) {
                    throw new IllegalStateException("more than one lifecycle manager for kind " + kind);
                }
                log.debug("lifecycle manager {} for kind {}", name, kind);
            }
        }

        //seal managers
        this.managers = Map.copyOf(map);
    }

    protected String resolve(@NotNull D dto) {
        String kind = dto.getKind();
        if (kind == null) {
            throw new IllegalArgumentException("missing kind in dto " + String.valueOf(dto.getId()));
        }

        return kind;
    }

    protected LifecycleManager<D> getManager(@NotNull String kind) {
        LifecycleManager<D> manager = managers.get(kind);
        if (manager == null) {
            manager = fallback;
        }
        if (manager == null) {
            throw new CoreRuntimeException("no lifecycle manager for kind " + kind);
        }

        return manager;
    }

    @Override
    public <O extends BaseDTO> O perform(@NotNull D dto, @NotNull String event) {
        return getManager(resolve(dto)).perform(dto, event);
    }

    @Override
    public <I extends Serializable, O extends BaseDTO> O perform(@NotNull D dto, @NotNull String event, I input) {
        return getManager(resolve(dto)).perform(dto, event, input);
    }

    @Override
    public <I extends Serializable, R extends Serializable> D perform(
        @NotNull D dto,
        @NotNull String event,
        I input,
        BiConsumer<D, R> effect
    ) {
        return getManager(resolve(dto)).perform(dto, event, input, effect);
    }

    @Override
    public List<ActionInfo> actions(@NotNull D dto) {
        return getManager(resolve(dto)).actions(dto);
    }

    @Override
    public List<StateInfo> states(@NotNull D dto) {
        return getManager(resolve(dto)).states(dto);
    }

    @Override
    public D handle(@NotNull D dto, String nexState) {
        return getManager(resolve(dto)).handle(dto, nexState);
    }

    @Override
    public <I extends Serializable> D handle(@NotNull D dto, String nexState, I input) {
        return getManager(resolve(dto)).handle(dto, nexState, input);
    }

    @Override
    public <I extends Serializable> D handle(@NotNull D dto, String nexState, I input, boolean traverse) {
        return getManager(resolve(dto)).handle(dto, nexState, input, traverse);
    }
}
