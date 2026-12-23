/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.listener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import it.smartcommunitylabdhub.audit.AuditEntry;
import it.smartcommunitylabdhub.audit.format.AuditRecordSerializer;
import it.smartcommunitylabdhub.audit.integrity.AuditChain;
import it.smartcommunitylabdhub.audit.integrity.CheckpointSigner;
import it.smartcommunitylabdhub.audit.publisher.AuditRecordFactory;
import it.smartcommunitylabdhub.audittests.Fixtures;
import it.smartcommunitylabdhub.audittests.RecordingSink;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.integration.channel.QueueChannel;
import org.springframework.messaging.support.MessageBuilder;

@ExtendWith(OutputCaptureExtension.class)
class AuditListenerTest {

    private static final Duration INTERVAL = Duration.ofSeconds(60);

    private final QueueChannel channel = new QueueChannel(100);
    private final RecordingSink sink = new RecordingSink();
    private final AtomicLong clock = new AtomicLong(1_000_000_000L);
    private AuditListener listener;

    private AuditListener listener(CheckpointSigner signer, long every) {
        listener = new AuditListener(channel, sink, new AuditRecordFactory(Fixtures.INSTANCE), new AuditRecordSerializer(), signer, null);
        listener.setCheckpointEvery(every);
        listener.setCheckpointInterval(INTERVAL);
        listener.setCheckpointGrace(Duration.ofSeconds(5));
        listener.setDrainTimeout(Duration.ofMillis(300));
        listener.setNanos(clock::get);
        return listener;
    }

    @AfterEach
    void stop() {
        if (listener != null) {
            listener.stop();
        }
    }

    private void send(String type) {
        channel.send(MessageBuilder.withPayload(Fixtures.record(type)).build());
    }

    private static String payload(AuditEntry e) {
        return new String(e.data());
    }

    private void advance(Duration d) {
        clock.addAndGet(d.toNanos());
    }

    @Test
    void checkpointAfterEveryRecords(CapturedOutput output) throws Exception {
        listener(null, 3).start();
        assertThat(output).contains("audit checkpoints are NOT signed");
        for (int i = 0; i < 4; i++) {
            send("e" + i);
        }
        assertThat(sink.next().record().event().getType()).isEqualTo("e0");
        assertThat(sink.next().record().event().getType()).isEqualTo("e1");
        assertThat(sink.next().record().event().getType()).isEqualTo("e2");
        AuditEntry cp = sink.next();
        assertThat(cp.record().event().getType()).isEqualTo(AuditChain.CHECKPOINT);
        assertThat(payload(cp)).isEqualTo("{\"closing\":false,\"records\":3,\"since\":3}");
        assertThat(cp.attributes()).doesNotContainKey("dssematerial").containsEntry("actor", "system").containsEntry("authflow", "internal");
        assertThat(cp.attributes().get("subject")).isEqualTo("it.smartcommunitylabdhub.audit.AuditRecord/" + listener.getChainId());
        assertThat(cp.attributes().get("source")).isEqualTo(AuditListener.class.getName());
        assertThat(sink.next().record().event().getType()).isEqualTo("e3");
    }

    @Test
    void checkpointAtTheIntervalIdleIncluded(CapturedOutput output) throws Exception {
        listener(null, 1000).start();
        send("e0");
        assertThat(sink.next().record().event().getType()).isEqualTo("e0");

        advance(INTERVAL);
        assertThat(payload(sink.next())).isEqualTo("{\"closing\":false,\"records\":1,\"since\":1}");
        //idle
        advance(INTERVAL);
        assertThat(payload(sink.next())).isEqualTo("{\"closing\":false,\"records\":1,\"since\":0}");
        assertThat(output).doesNotContain("late by");
        //nothing in between
        assertThat(sink.entries.poll(600, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void lateCheckpointLogged(CapturedOutput output) throws Exception {
        listener(null, 1000).start();
        //the listener runs
        send("e0");
        sink.next();
        advance(INTERVAL.plusSeconds(30));
        assertThat(payload(sink.next())).isEqualTo("{\"closing\":false,\"records\":1,\"since\":1}");
        assertThat(output).contains("audit checkpoint late by 30000 ms");
    }

    @Test
    void closingCheckpointAfterTheDrainBeforeFlush() throws Exception {
        CheckpointSigner signer = CheckpointSigner.of(Fixtures.ed25519("k"), null);
        listener(signer, 1000).start();
        send("e0");
        sink.next();
        listener.stop();
        //sent after the stop: never written
        send("late");

        AuditEntry closing = sink.next();
        assertThat(payload(closing)).isEqualTo("{\"closing\":true,\"records\":1,\"since\":1}");
        assertThat(closing.attributes()).containsKey("dssematerial");
        assertThat(sink.calls).containsExactly("check", "write e0", "write audit.checkpoint", "flush");
        assertThat(listener.isRunning()).isFalse();
    }

    @Test
    void stopDrainsPendingRecords() throws Exception {
        listener(null, 2);
        //queued before the listener runs
        for (int i = 0; i < 5; i++) {
            send("e" + i);
        }
        listener.start();
        listener.stop();
        assertThat(sink.calls).containsExactly(
            "check",
            "write e0",
            "write e1",
            "write audit.checkpoint",
            "write e2",
            "write e3",
            "write audit.checkpoint",
            "write e4",
            "write audit.checkpoint",
            "flush"
        );
    }

    @Test
    void stopIsPrompt() {
        listener(null, 1000).start();
        long start = System.nanoTime();
        listener.stop();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void invalidRecordRejectedChainGoesOn(CapturedOutput output) throws Exception {
        listener(null, 1000).start();
        channel.send(MessageBuilder.withPayload(Fixtures.record(Fixtures.invalid(), null)).build());
        send("e1");
        AuditEntry next = sink.next();
        assertThat(next.record().event().getType()).isEqualTo("e1");
        assertThat(next.attributes().get("prevhash")).isEqualTo("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> assertThat(output).contains("rejected"));
    }

    @Test
    void failingCheckStopsTheStart() {
        sink.checkFailure = new java.io.IOException("read only");
        assertThatThrownBy(() -> listener(null, 10).start()).isInstanceOf(IllegalStateException.class).hasMessageContaining(
            "read only"
        );
        assertThat(listener.isRunning()).isFalse();
    }
}
