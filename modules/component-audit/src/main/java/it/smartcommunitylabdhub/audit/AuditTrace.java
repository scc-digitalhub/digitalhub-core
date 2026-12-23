/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit;

import org.springframework.util.Assert;

/**
 * W3C trace context of the operation: trace id (32 hex) and span id (16 hex)
 */
public record AuditTrace(String traceId, String spanId) {
    public AuditTrace {
        Assert.isTrue(traceId != null && traceId.matches("[0-9a-f]{32}"), "invalid trace id");
        Assert.isTrue(spanId != null && spanId.matches("[0-9a-f]{16}"), "invalid span id");
    }

    /**
     * traceparent value (version 00), sampled flag not recorded
     */
    public String traceparent() {
        return "00-" + traceId + "-" + spanId + "-00";
    }
}
