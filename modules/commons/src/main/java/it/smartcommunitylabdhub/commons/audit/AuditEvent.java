/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.audit;

import java.io.Serializable;
import lombok.Getter;
import lombok.ToString;
import org.springframework.util.Assert;

/**
 * One operation on one target, as published by its producer. Every field is required: an event with nothing to add
 * carries an empty payload. Core wraps it in an envelope (sender, initiator, trace, project) on publish.
 *
 * <ul>
 *   <li>type: stable name of the event (ex. entity.create, secret.read), not validated against registries</li>
 *   <li>target: what the operation acted on</li>
 *   <li>result: outcome of the operation, as free string (ex. ok, error: message, rejected: reason)</li>
 *   <li>payload: what else describes the operation, per type: no personal data, secrets, bearer material or
 *   action input</li>
 * </ul>
 *
 * @param <T> payload
 * @param <E> target type
 */
@Getter
@ToString
public class AuditEvent<T extends Serializable, E> {

    private final String type;
    private final AuditTarget<E> target;
    private final String result;
    private final T payload;

    public AuditEvent(String type, AuditTarget<E> target, String result, T payload) {
        Assert.hasText(type, "type is required");
        Assert.notNull(target, "target is required");
        Assert.hasText(result, "result is required");
        Assert.notNull(payload, "payload is required");
        this.type = type;
        this.target = target;
        this.result = result;
        this.payload = payload;
    }
}
