/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.audit;

/**
 * Write only bus for audit events. Publish where the operation happens, once its outcome is known.
 */
public interface AuditPublisher {
    /**
     * Record the event: never throws and never fails the caller, an event that can not be recorded is logged
     */
    void publish(AuditEvent<?, ?> event);
}
