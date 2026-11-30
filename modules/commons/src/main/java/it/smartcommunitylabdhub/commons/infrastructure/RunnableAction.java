/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.commons.infrastructure;

/**
 * What has to be DONE on a runnable: the command carried by a RunnableOperation
 */
public enum RunnableAction {
    RUN,
    STOP,
    RESUME,
    DELETE,
}
