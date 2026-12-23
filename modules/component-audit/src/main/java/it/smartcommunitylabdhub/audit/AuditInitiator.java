/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit;

import org.springframework.util.Assert;

/**
 * Who asked: the real user (actor), on whose behalf the operation runs (owner), as opaque user ids, and how the
 * actor's credential was verified (flow)
 */
public record AuditInitiator(String actor, String owner, String flow) {
    public static final String SYSTEM = "system";
    public static final String ANONYMOUS = "anonymous";
    public static final String UNKNOWN = "unknown";

    public static final String FLOW_INTERNAL = "internal";
    public static final String FLOW_ANONYMOUS = "anonymous";
    public static final String FLOW_UNKNOWN = "unknown";

    public AuditInitiator {
        Assert.hasText(actor, "actor is required");
        Assert.hasText(owner, "owner is required");
        Assert.hasText(flow, "flow is required");
    }

    public static AuditInitiator system() {
        return new AuditInitiator(SYSTEM, SYSTEM, FLOW_INTERNAL);
    }
}
