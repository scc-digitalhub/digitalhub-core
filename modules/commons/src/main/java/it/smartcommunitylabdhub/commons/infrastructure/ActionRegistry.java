/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.infrastructure;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.util.Set;

/**
 * Registry of the LOGICAL actions for an entity type
 */
public interface ActionRegistry<D extends BaseDTO> {
    /**
     * Find the action for the given name and kind: a kind specific action wins over a generic one
     *
     * @return the action definition, or null when the name is not an action (ex. an FSM event)
     */
    @Nullable
    ActionDefinition<D> getAction(@NotNull String action, @Nullable String kind);

    /**
     * An action with its declaration
     *
     * @param name      the action name
     * @param action    the action
     * @param states    the states allowing the action, empty for any state
     * @param inputType the input type accepted by the action
     */
    record ActionDefinition<D extends BaseDTO>(
        String name,
        Action<D, ?, ?> action,
        Set<String> states,
        Class<?> inputType
    ) {}
}
