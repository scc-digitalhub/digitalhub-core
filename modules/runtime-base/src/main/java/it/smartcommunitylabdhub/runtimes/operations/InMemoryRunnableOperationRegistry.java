/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtimes.operations;

import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.util.Assert;

/**
 * Non durable registry: commands do not survive a restart
 */
public class InMemoryRunnableOperationRegistry implements RunnableOperationRegistry {

    private static final InMemoryRunnableOperationRegistry SHARED = new InMemoryRunnableOperationRegistry();

    public static InMemoryRunnableOperationRegistry shared() {
        return SHARED;
    }

    private final Map<String, RunnableOperationEntry> entries = new ConcurrentHashMap<>();

    @Override
    public RunnableOperationEntry put(@NotNull RunnableOperation<?> operation) {
        Assert.notNull(operation, "operation can not be null");
        Assert.hasText(operation.getId(), "operation id can not be null or empty");

        RunnableOperationEntry entry = new RunnableOperationEntry(
            operation.getId(),
            UUID.randomUUID().toString(),
            operation,
            Instant.now(),
            null,
            0
        );
        entries.put(entry.id(), entry);
        return entry;
    }

    @Override
    @Nullable
    public RunnableOperationEntry get(@NotNull String id) {
        return entries.get(id);
    }

    @Override
    @Nullable
    public RunnableOperationEntry attempt(@NotNull String id, @NotNull String operationId) {
        RunnableOperationEntry entry = entries.computeIfPresent(id, (k, e) ->
            e.operationId().equals(operationId)
                ? new RunnableOperationEntry(e.id(), e.operationId(), e.operation(), e.startedAt(), Instant.now(), e.attempts() + 1)
                : e
        );

        //replaced meanwhile: not ours anymore
        return entry != null && entry.operationId().equals(operationId) ? entry : null;
    }

    @Override
    public void remove(@NotNull String id, @NotNull String operationId) {
        entries.computeIfPresent(id, (k, e) -> e.operationId().equals(operationId) ? null : e);
    }

    @Override
    public List<RunnableOperationEntry> list() {
        return List.copyOf(entries.values());
    }

    @Override
    public boolean isPending(@NotNull String id) {
        return entries.containsKey(id);
    }
}
