/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit;

import it.smartcommunitylabdhub.commons.audit.AuditEvent;
import java.time.Instant;
import org.springframework.lang.Nullable;
import org.springframework.util.Assert;

/**
 * The envelope of an audit event, built by core in the caller's thread: only the project may be absent
 */
public record AuditRecord(
    String id,
    Instant timestamp,
    String instance,
    AuditSender sender,
    AuditInitiator initiator,
    AuditTrace trace,
    @Nullable String project,
    AuditEvent<?, ?> event
) {
    public AuditRecord {
        Assert.hasText(id, "id is required");
        Assert.notNull(timestamp, "timestamp is required");
        Assert.hasText(instance, "instance is required");
        Assert.notNull(sender, "sender is required");
        Assert.notNull(initiator, "initiator is required");
        Assert.notNull(trace, "trace is required");
        Assert.notNull(event, "event is required");
    }
}
