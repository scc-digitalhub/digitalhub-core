/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit;

import java.util.Map;
import org.springframework.util.Assert;

/**
 * A sealed record, as sinks persist it: the envelope, every CloudEvents attribute in output order (chain attributes
 * included), the canonical payload as hashed, and the structured CloudEvent (JSON, one line)
 */
public record AuditEntry(AuditRecord record, Map<String, String> attributes, byte[] data, byte[] json) {
    public AuditEntry {
        Assert.notNull(record, "record is required");
        Assert.notNull(attributes, "attributes are required");
        Assert.notNull(data, "data is required");
        Assert.notNull(json, "json is required");
        attributes = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(attributes));
    }
}
