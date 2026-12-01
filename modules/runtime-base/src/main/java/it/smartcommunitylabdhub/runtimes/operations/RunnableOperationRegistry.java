/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtimes.operations;

import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/**
 * Durable log of the commands in progress on runnables, on the framework side.
 *
 * Commands are self contained (action + wanted runnable): an entry left open (restart, retryable failure)
 * is performed again. Replace rules (latest wins, DELETE is terminal) belong to the caller.
 */
public interface RunnableOperationRegistry {
    /**
     * Record the operation as the pending command of its runnable, replacing any previous one
     */
    RunnableOperationEntry put(@NotNull RunnableOperation<?> operation);

    @Nullable
    RunnableOperationEntry get(@NotNull String id);

    /**
     * Count an attempt of the pending command, if still the given one
     */
    @Nullable
    RunnableOperationEntry attempt(@NotNull String id, @NotNull String operationId);

    /**
     * Close the pending command, only if still the given one (not replaced meanwhile)
     */
    void remove(@NotNull String id, @NotNull String operationId);

    List<RunnableOperationEntry> list();

    /**
     * True when a command is pending for the runnable: observers skip it
     */
    boolean isPending(@NotNull String id);
}
