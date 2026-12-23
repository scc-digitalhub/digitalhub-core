/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.audit;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import java.io.Serializable;

/**
 * Audit publisher for one entity type: builds the event from the dto (target, kind) and hands its project to the
 * envelope
 *
 * @param <D> entity type
 */
public interface EntityAuditPublisher<D extends BaseDTO> {
    Class<D> getType();

    /**
     * Record the event: never throws and never fails the caller, an event that can not be recorded is logged
     */
    <T extends Serializable> void publish(String type, D dto, String result, T payload);
}
