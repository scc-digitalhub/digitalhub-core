/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audittests;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import it.smartcommunitylabdhub.audit.format.AuditRecordSerializer;
import it.smartcommunitylabdhub.audit.integrity.CheckpointSigner;
import it.smartcommunitylabdhub.audit.listener.AuditListener;
import it.smartcommunitylabdhub.audit.publisher.AuditPublisherImpl;
import it.smartcommunitylabdhub.audit.publisher.AuditRecordFactory;
import it.smartcommunitylabdhub.audit.sinks.FileAuditSink;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.integration.channel.QueueChannel;

/**
 * Publisher, channel, listener and file sink, verified from the files by an independent verifier
 */
class AuditTrailEndToEndTest {

    private static final long EVERY = 5;
    private static final Duration INTERVAL = Duration.ofSeconds(60);
    private static final Duration GRACE = Duration.ofSeconds(5);

    @TempDir
    Path tmp;

    private CheckpointSigner signer;
    private AuditVerifier verifier;
    private List<String> lines;

    @BeforeEach
    void trail() throws Exception {
        signer = CheckpointSigner.of(new JWKSet(new ECKeyGenerator(Curve.P_256).keyID("audit-ec").generate()), null);
        verifier = new AuditVerifier(signer.getPublicKey(), "SHA256withECDSAinP1363Format", EVERY, INTERVAL, GRACE);

        QueueChannel channel = new QueueChannel(100);
        AuditRecordFactory factory = new AuditRecordFactory(Fixtures.INSTANCE);
        AuditPublisherImpl publisher = new AuditPublisherImpl(channel, factory, Duration.ofMillis(100));
        //rotate at every checkpoint
        FileAuditSink sink = new FileAuditSink(tmp, 1);
        AuditListener listener = new AuditListener(channel, sink, factory, new AuditRecordSerializer(), signer, publisher);
        listener.setCheckpointEvery(EVERY);
        listener.setCheckpointInterval(INTERVAL);
        listener.setCheckpointGrace(GRACE);

        listener.start();
        for (int i = 0; i < 12; i++) {
            publisher.publish(Fixtures.event("test.done", "e" + i));
        }
        publisher.forType(Widget.class).publish("widget.created", new Widget("w1", "widget+run", "prj1"), "ok", new Fixtures.Payload("w1", 1));
        listener.stop();

        lines = AuditVerifier.lines(tmp, listener.getChainId());
    }

    @Test
    void writtenTrailVerifies() throws Exception {
        //13 events, checkpoints after 5 and 10, the closing one
        assertThat(lines).hasSize(16);
        try (Stream<Path> files = Files.list(tmp)) {
            assertThat(files).hasSize(3);
        }
        assertThat(lines.get(15)).contains("\"closing\":true,\"records\":13,\"since\":3");
        assertThat(lines.get(14)).contains("\"subject\":\"WIDGET/w1\"", "\"project\":\"prj1\"", "\"kind\":\"widget+run\"");
        assertThat(verifier.verify(lines)).isEmpty();
    }

    @Test
    void editedRecordDetected() throws Exception {
        List<String> edited = new ArrayList<>(lines);
        edited.set(2, edited.get(2).replace("\"name\":\"e2\"", "\"name\":\"eX\""));
        assertThat(edited.get(2)).isNotEqualTo(lines.get(2));
        assertThat(verifier.verify(edited)).anyMatch(e -> e.startsWith("3 ") && e.contains("prevhash"));

        //an edited attribute in the chain extensions
        edited = new ArrayList<>(lines);
        edited.set(2, edited.get(2).replace("\"result\":\"ok\"", "\"result\":\"ko\""));
        assertThat(verifier.verify(edited)).anyMatch(e -> e.contains("prevhash"));
    }

    @Test
    void editedCheckpointDetected() throws Exception {
        List<String> edited = new ArrayList<>(lines);
        assertThat(edited.get(5)).contains("audit.checkpoint");
        edited.set(5, edited.get(5).replace("\"records\":5", "\"records\":4"));
        assertThat(verifier.verify(edited)).anyMatch(e -> e.contains("signed core does not match"));
    }

    @Test
    void removedRecordDetected() throws Exception {
        List<String> removed = new ArrayList<>(lines);
        removed.remove(7);
        assertThat(verifier.verify(removed)).anyMatch(e -> e.contains("prevhash")).anyMatch(e -> e.contains("counts"));
    }

    @Test
    void reorderedRecordsDetected() throws Exception {
        List<String> reordered = new ArrayList<>(lines);
        Collections.swap(reordered, 1, 2);
        assertThat(verifier.verify(reordered)).anyMatch(e -> e.contains("prevhash"));
    }

    @Test
    void truncatedTrailDetected() throws Exception {
        //the tail cut: links still hold, the chain is not closed
        List<String> truncated = new ArrayList<>(lines.subList(0, 13));
        assertThat(verifier.verify(truncated)).containsExactly("chain not closed: truncated, unless the process stopped abruptly");
        //a whole segment removed from the middle
        List<String> gap = new ArrayList<>(lines.subList(0, 6));
        gap.addAll(lines.subList(11, 16));
        assertThat(verifier.verify(gap)).anyMatch(e -> e.contains("prevhash"));
    }
}
