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

package it.smartcommunitylabdhub.fsm;

import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.util.Optional;
import lombok.Getter;

/**
 * Transition representation: an event (edge) towards a new state (node).
 * Can define internal logic to handle side effects as callback
 *
 * @param <S> The type of the states.
 * @param <E> The type of the events.
 * @param <C> The type of the context.
 * @param <I> The type of the input (side effect)
 * @param <R> The type of the return (side effect)
 *
 * A transition can be declared DETACHED: the step is written as usual, then the effects of the
 * reached stage run detached from the caller (in order, without time bounds).
 *
 * A transition can declare the type of its INPUT: the FSM checks the input before executing (a null
 * input is always accepted), a mismatch is an invalid transition (nothing is executed). Typed logic
 * casts the input on entry (erasure): declare the type whenever the logic is typed on its input.
 *
 * A transition with an event can be declared ACTIONABLE: its event is also an action callers can invoke
 * (ex. via the API), next to the logical actions. Core can always perform every event; the flag only
 * says which events are offered to callers. An event is actionable on all its transitions or on none.
 */
public class Transition<S, E, C> {

    // event definition
    @Getter
    @Nullable
    private final E event;

    // destination state
    @Getter
    @NotNull
    private final S nextState;

    @Nullable
    private final TransitionLogic<S, E, C, ?, ?> internalLogic;

    // detached execution of effects
    @Getter
    private final boolean detached;

    // declared input type, null accepts any input
    @Getter
    @Nullable
    private final Class<?> inputType;

    // event offered as an action to callers
    @Getter
    private final boolean actionable;

    public Transition(@Nullable E event, @NotNull S nextState, @Nullable TransitionLogic<S, E, C, ?, ?> internalLogic) {
        this(event, nextState, internalLogic, false);
    }

    public Transition(
        @Nullable E event,
        @NotNull S nextState,
        @Nullable TransitionLogic<S, E, C, ?, ?> internalLogic,
        boolean detached
    ) {
        this(event, nextState, internalLogic, detached, null);
    }

    public Transition(
        @Nullable E event,
        @NotNull S nextState,
        @Nullable TransitionLogic<S, E, C, ?, ?> internalLogic,
        boolean detached,
        @Nullable Class<?> inputType
    ) {
        this(event, nextState, internalLogic, detached, inputType, false);
    }

    public Transition(
        @Nullable E event,
        @NotNull S nextState,
        @Nullable TransitionLogic<S, E, C, ?, ?> internalLogic,
        boolean detached,
        @Nullable Class<?> inputType,
        boolean actionable
    ) {
        if (actionable && event == null) {
            throw new IllegalArgumentException("only transitions with an event can be actionable");
        }

        this.event = event;
        this.nextState = nextState;
        this.internalLogic = internalLogic;
        this.detached = detached;
        this.inputType = inputType;
        this.actionable = actionable;
    }

    /**
     * Check if the given input is accepted by the transition: null is always accepted, otherwise it
     * must match the declared type (when declared)
     */
    public boolean accepts(@Nullable Object input) {
        return input == null || inputType == null || inputType.isInstance(input);
    }

    @SuppressWarnings("unchecked")
    public <I, R> Optional<TransitionLogic<S, E, C, I, R>> getInternalLogic() {
        return Optional.ofNullable((TransitionLogic<S, E, C, I, R>) internalLogic);
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + ((event == null) ? 0 : event.hashCode());
        result = prime * result + ((nextState == null) ? 0 : nextState.hashCode());
        return result;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null) return false;
        if (getClass() != obj.getClass()) return false;
        Transition<?, ?, ?> other = (Transition<?, ?, ?>) obj;
        if (event == null) {
            if (other.event != null) return false;
        } else if (!event.equals(other.event)) return false;
        if (nextState == null) {
            if (other.nextState != null) return false;
        } else if (!nextState.equals(other.nextState)) return false;
        return true;
    }

    /**
     * Builder
     */
    public static class Builder<S, E, C> {

        private E event;
        private S nextState;
        private TransitionLogic<S, E, C, ?, ?> internalLogic = null;
        private boolean detached = false;
        private Class<?> inputType = null;
        private boolean actionable = false;

        // public Builder() {}

        public Builder<S, E, C> event(E event) {
            this.event = event;
            return this;
        }

        public Builder<S, E, C> nextState(S nextState) {
            this.nextState = nextState;
            return this;
        }

        public <I, R> Builder<S, E, C> withInternalLogic(@Nullable TransitionLogic<S, E, C, I, R> internalLogic) {
            this.internalLogic = internalLogic;
            return this;
        }

        /**
         * Typed logic: the input type is declared along with the logic, the compiler binds them
         */
        public <I, R> Builder<S, E, C> withInternalLogic(
            @NotNull Class<I> inputType,
            @Nullable TransitionLogic<S, E, C, I, R> internalLogic
        ) {
            this.inputType = inputType;
            this.internalLogic = internalLogic;
            return this;
        }

        /**
         * Declare the type of the input accepted by the transition
         */
        public Builder<S, E, C> input(@Nullable Class<?> inputType) {
            this.inputType = inputType;
            return this;
        }

        /**
         * Declare the transition as detached: the effects of the reached stage run detached
         */
        public Builder<S, E, C> detached() {
            this.detached = true;
            return this;
        }

        /**
         * Declare the event of the transition as an action callers can invoke
         */
        public Builder<S, E, C> actionable() {
            this.actionable = true;
            return this;
        }

        public Transition<S, E, C> build() {
            return new Transition<>(event, nextState, internalLogic, detached, inputType, actionable);
        }
    }
}
