/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.audit;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import java.io.Serializable;
import lombok.Getter;
import lombok.ToString;
import org.springframework.util.Assert;

/**
 * An audit event whose target is an entity, with its kind
 *
 * @param <T> payload
 * @param <E> entity type
 */
@Getter
@ToString(callSuper = true)
public class EntityAuditEvent<T extends Serializable, E extends BaseDTO> extends AuditEvent<T, E> {

    private final String kind;

    public EntityAuditEvent(String type, AuditTarget<E> target, String kind, String result, T payload) {
        super(type, target, result, payload);
        Assert.hasText(kind, "kind is required");
        this.kind = kind;
    }
}
