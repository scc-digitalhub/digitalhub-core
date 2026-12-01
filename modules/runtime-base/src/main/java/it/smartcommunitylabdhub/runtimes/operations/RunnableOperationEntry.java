/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtimes.operations;

import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;
import jakarta.annotation.Nullable;
import java.time.Instant;

/**
 * A pending command for a runnable (one per runnable id). The operation id identifies this command:
 * a newer command for the same runnable replaces it with a new id.
 */
public record RunnableOperationEntry(
    String id,
    String operationId,
    RunnableOperation<?> operation,
    Instant startedAt,
    @Nullable Instant lastAttempt,
    int attempts
) {}
