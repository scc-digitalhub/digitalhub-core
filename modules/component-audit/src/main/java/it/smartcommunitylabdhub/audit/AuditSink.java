/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit;

/**
 * Persists sealed audit entries: one sink runs, chosen by the admin (audit.sink.type). Called by the single audit
 * listener thread, in chain order.
 */
public interface AuditSink {
    /**
     * Probe the store at startup, without writing records: a failure stops the startup
     */
    void check() throws Exception;

    /**
     * Persist one entry: buffering is the sink's choice, and the sink's loss
     */
    void write(AuditEntry entry) throws Exception;

    /**
     * Called at shutdown, after the channel is drained and the chain closed
     */
    void flush() throws Exception;
}
