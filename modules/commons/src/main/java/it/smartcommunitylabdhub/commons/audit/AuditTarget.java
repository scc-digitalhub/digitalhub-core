/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.audit;

import java.io.Serializable;
import org.springframework.util.Assert;

/**
 * What an audited operation acted on: class and id. Named after CADF: the subject is the actor, in the envelope.
 */
public record AuditTarget<C>(Class<? extends C> type, String id) implements Serializable {
    public AuditTarget {
        Assert.notNull(type, "target type is required");
        Assert.hasText(id, "target id is required");
    }
}
