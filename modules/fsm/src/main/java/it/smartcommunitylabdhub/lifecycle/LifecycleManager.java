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

import it.smartcommunitylabdhub.commons.models.actions.ActionInfo;
import it.smartcommunitylabdhub.commons.models.actions.StateInfo;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.status.StatusDTO;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.List;
import java.util.function.BiConsumer;

public interface LifecycleManager<D extends BaseDTO & StatusDTO> {
    /*
     * Perform lifecycle operation from events
     */

    /**
     * Perform an action on the object. GENUINE actions are FSM events (one step on the object, the
     * result is the object itself); LOGICAL actions (registered via {@code @ActionType}) do not
     * modify the object and produce something else (ex. RUN on a function produces a run).
     *
     * The caller asks for a specific action and must know its result type.
     */
    public <O extends BaseDTO> O perform(@NotNull D dto, @NotNull String event);

    /**
     * Perform an action on the object with an input, see {@link #perform(BaseDTO, String)}
     */
    public <I extends Serializable, O extends BaseDTO> O perform(
        @NotNull D dto,
        @NotNull String event,
        @Nullable I input
    );

    /**
     * Perform an FSM event (GENUINE actions only) with a caller effect, run once per written step
     */
    public <I extends Serializable, R extends Serializable> D perform(
        @NotNull D dto,
        @NotNull String event,
        @Nullable I input,
        @Nullable BiConsumer<D, R> effect
    );

    /**
     * The actions callers can invoke on objects of the kind of the given object: actionable events of the
     * lifecycle and logical actions, each with the states it is available from. Depends only on the kind,
     * never on the current state: callers resolve availability against the state of the object.
     */
    public List<ActionInfo> actions(@NotNull D dto);

    /**
     * The states objects of the kind of the given object can take, each with its properties (transient: core
     * leaves it on its own). Depends only on the kind, never on the current state; the transitions stay internal.
     */
    public List<StateInfo> states(@NotNull D dto);

    /*
     * Handle lifecycle events from state changes
     */
    public D handle(@NotNull D dto, String nexState);

    public <I extends Serializable> D handle(@NotNull D dto, String nexState, @Nullable I input);

    /**
     * Handle a state change. With traverse (the default of the other variants) the shortest path is
     * planned: internal use only, possibly many steps. Without traverse only a DIRECT transition is
     * taken, one step, as for observed states (ex. runnable callbacks): no direct transition throws
     * InvalidTransitionException and nothing is written.
     */
    public <I extends Serializable> D handle(
        @NotNull D dto,
        String nexState,
        @Nullable I input,
        boolean traverse
    );
}
