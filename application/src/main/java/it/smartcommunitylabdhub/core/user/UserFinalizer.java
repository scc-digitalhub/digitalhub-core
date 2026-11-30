/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.user;

import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import jakarta.validation.constraints.NotNull;

/**
 * User finalizer: removes what the user owns when the user is deleted.
 *
 * Finalizers run in @Order, every one of them even when a previous one fails. They must be idempotent
 * (a failed user delete is retried by deleting again) and attempt every item, throwing at the end when
 * some failed.
 */
@FunctionalInterface
public interface UserFinalizer {
    void finalize(@NotNull String user) throws CoreRuntimeException;
}
