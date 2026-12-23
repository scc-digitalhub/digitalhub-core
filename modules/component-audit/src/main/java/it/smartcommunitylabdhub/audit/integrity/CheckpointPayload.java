/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.integrity;

import java.io.Serializable;

/**
 * Payload of audit.checkpoint: event records in the chain so far (checkpoints excluded), since the previous checkpoint
 * (0 for an idle one), and whether it closes the chain at a graceful shutdown
 */
public record CheckpointPayload(long records, long since, boolean closing) implements Serializable {}
