/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit;

import org.springframework.util.Assert;

/**
 * The class that published the event (fully qualified, proxy suffix stripped) and its package
 */
public record AuditSender(String className, String packageName) {
    public AuditSender {
        Assert.hasText(className, "class is required");
        Assert.notNull(packageName, "package is required");
    }
}
