/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.infrastructure;

import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.util.Assert;

/**
 * Command envelope from the core to the frameworks: the action to perform on the runnable.
 *
 * The runnable is the wanted definition for the whole run ("I want this run like this"); its state is
 * never a command: frameworks only write observed states. Outcomes travel back as RunnableChangedEvent.
 */
@Getter
@ToString
@NoArgsConstructor
@AllArgsConstructor
public class RunnableOperation<R extends RunRunnable> implements Serializable {

    private RunnableAction action;
    private R runnable;

    public static <R extends RunRunnable> RunnableOperation<R> of(@NotNull RunnableAction action, @NotNull R runnable) {
        Assert.notNull(action, "action can not be null");
        Assert.notNull(runnable, "runnable can not be null");
        return new RunnableOperation<>(action, runnable);
    }

    /**
     * Key of the operation (partitioning, one pending operation per runnable): the runnable id
     */
    public String getId() {
        return runnable != null ? runnable.getId() : null;
    }
}
