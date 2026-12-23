/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.publisher;

import it.smartcommunitylabdhub.commons.audit.AuditTarget;
import it.smartcommunitylabdhub.commons.audit.EntityAuditEvent;
import it.smartcommunitylabdhub.commons.audit.EntityAuditPublisher;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import java.io.Serializable;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.Assert;

/**
 * Entity publisher for one type: the target and kind come from the dto, its project goes to the envelope
 */
@Slf4j
public class DefaultEntityAuditPublisher<D extends BaseDTO> implements EntityAuditPublisher<D> {

    private final Class<D> type;
    private final AuditPublisherImpl publisher;

    public DefaultEntityAuditPublisher(Class<D> type, AuditPublisherImpl publisher) {
        Assert.notNull(type, "type is required");
        Assert.notNull(publisher, "publisher is required");
        this.type = type;
        this.publisher = publisher;
    }

    @Override
    public Class<D> getType() {
        return type;
    }

    @Override
    public <T extends Serializable> void publish(String type, D dto, String result, T payload) {
        try {
            Assert.notNull(dto, "dto is required");
            EntityAuditEvent<T, D> event = new EntityAuditEvent<>(
                type,
                new AuditTarget<>(this.type, dto.getId()),
                dto.getKind(),
                result,
                payload
            );
            publisher.publish(event, dto.getProject());
        } catch (RuntimeException e) {
            log.error("audit event {} for {} not recorded: {}", type, this.type.getSimpleName(), e.getMessage());
        }
    }
}
