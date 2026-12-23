/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.config;

import static org.assertj.core.api.Assertions.assertThat;

import it.smartcommunitylabdhub.audit.listener.AuditListener;
import it.smartcommunitylabdhub.audit.publisher.AuditPublisherImpl;
import it.smartcommunitylabdhub.commons.audit.AuditPublisher;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AuditConfigTest {

    @TempDir
    Path tmp;

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(AuditConfig.class)
        .withPropertyValues("application.name=test-platform");

    @Test
    void startsWithTheFileSink() {
        runner
            .withPropertyValues("audit.sink.file.path=" + tmp.resolve("audit"))
            .run(ctx -> {
                assertThat(ctx).hasNotFailed();
                assertThat(ctx.getBean(AuditPublisher.class)).isInstanceOf(AuditPublisherImpl.class);
                assertThat(ctx.getBean(AuditListener.class).isRunning()).isTrue();
                assertThat(tmp.resolve("audit")).isDirectory();
            });
        //closed on shutdown
        assertThat(tmp.resolve("audit").toFile().list()).hasSize(1);
    }

    @Test
    void failingCheckStopsTheStartup() throws Exception {
        Path busy = Files.writeString(tmp.resolve("busy"), "x");
        runner
            .withPropertyValues("audit.sink.file.path=" + busy)
            .run(ctx -> {
                assertThat(ctx).hasFailed();
                assertThat(ctx.getStartupFailure()).rootCause().isInstanceOf(java.nio.file.FileAlreadyExistsException.class);
            });
    }

    @Test
    void unknownSinkTypeStopsTheStartup() {
        runner
            .withPropertyValues("audit.sink.type=nowhere")
            .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void disabledRecordsNothing() {
        runner
            .withPropertyValues("audit.enabled=false", "audit.sink.file.path=" + tmp.resolve("audit"))
            .run(ctx -> {
                assertThat(ctx).hasNotFailed();
                assertThat(ctx).doesNotHaveBean(AuditListener.class);
                assertThat(ctx).hasSingleBean(AuditPublisher.class);
            });
        assertThat(tmp.resolve("audit")).doesNotExist();
    }
}
