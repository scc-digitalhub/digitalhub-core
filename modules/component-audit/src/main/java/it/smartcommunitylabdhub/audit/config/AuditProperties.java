/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.config;

import java.time.Duration;
import lombok.Getter;
import org.springframework.util.unit.DataSize;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Audit trail settings, all set by the admin
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "audit")
public class AuditProperties {

    private boolean enabled = true;
    private Queue queue = new Queue();
    private Integrity integrity = new Integrity();
    private Sink sink = new Sink();

    @Getter
    @Setter
    public static class Queue {

        private int capacity = 10000;
        private Duration offerTimeout = Duration.ofMillis(500);
        private Duration drainTimeout = Duration.ofSeconds(10);
        //largest canonical payload recorded
        private DataSize maxPayloadSize = DataSize.ofMegabytes(1);
    }

    @Getter
    @Setter
    public static class Integrity {

        private long checkpointEvery = 1000;
        private Duration checkpointInterval = Duration.ofSeconds(60);
        private Duration checkpointGrace = Duration.ofSeconds(5);
        private Keystore keystore = new Keystore();
    }

    @Getter
    @Setter
    public static class Keystore {

        private String path;
        private String kid;
    }

    @Getter
    @Setter
    public static class Sink {

        private String type = "file";
        private File file = new File();
    }

    @Getter
    @Setter
    public static class File {

        private String path = "./data/audit";
        //MB
        private long rotateSize = 100;
    }
}
