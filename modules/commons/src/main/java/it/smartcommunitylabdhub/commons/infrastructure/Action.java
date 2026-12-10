/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.infrastructure;

import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;

/**
 * LOGICAL action on an object: it does not modify the object (no state change, no write), it
 * produces something else via services and lifecycle managers (ex. a run from a function).
 *
 * Declared via {@code @ActionType}, served by the lifecycle manager of the type via perform(action):
 * the caller asks for a specific action and must know its result type.
 *
 * The input type is resolved from the generics of the implementing class: inputs of other types are
 * rejected before calling the action.
 *
 * @param <D> the type of the object
 * @param <I> the type of the input
 * @param <O> the type of the result
 */
public interface Action<D extends BaseDTO, I extends Serializable, O extends BaseDTO> {
    /**
     * Perform the action on the STORED object, on behalf of the caller (the owner of what is created)
     *
     * @param action the action name
     * @param dto    the stored object, never modified
     * @param input  the optional input
     * @return the result
     */
    O perform(@NotNull String action, @NotNull D dto, @Nullable I input) throws CoreRuntimeException;
}
