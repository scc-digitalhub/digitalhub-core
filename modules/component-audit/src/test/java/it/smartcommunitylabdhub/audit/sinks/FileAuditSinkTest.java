/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.sinks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.smartcommunitylabdhub.audit.AuditEntry;
import it.smartcommunitylabdhub.audit.AuditRecord;
import it.smartcommunitylabdhub.audit.format.AuditRecordSerializer;
import it.smartcommunitylabdhub.audit.integrity.AuditChain;
import it.smartcommunitylabdhub.audit.integrity.CheckpointPayload;
import it.smartcommunitylabdhub.audittests.Fixtures;
import it.smartcommunitylabdhub.commons.audit.AuditEvent;
import it.smartcommunitylabdhub.commons.audit.AuditTarget;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileAuditSinkTest {

    @TempDir
    Path tmp;

    private final AuditRecordSerializer serializer = new AuditRecordSerializer();

    private AuditEntry checkpoint(AuditChain chain) {
        AuditRecord record = Fixtures.record(
            new AuditEvent<>(
                AuditChain.CHECKPOINT,
                new AuditTarget<>(AuditRecord.class, chain.getChainId()),
                "ok",
                new CheckpointPayload(chain.getRecords(), chain.getSince(), false)
            ),
            null
        );
        return chain.checkpoint(record);
    }

    private List<String> files() throws Exception {
        try (Stream<Path> s = Files.list(tmp)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void checkCreatesTheDirectoryWithoutRecords() throws Exception {
        Path dir = tmp.resolve("a/b");
        new FileAuditSink(dir, 100).check();
        assertThat(dir).isDirectory();
        try (Stream<Path> s = Files.list(dir)) {
            assertThat(s).isEmpty();
        }
    }

    @Test
    void checkFailsWhenItCanNotWrite() throws Exception {
        Path file = Files.writeString(tmp.resolve("busy"), "x");
        assertThatThrownBy(() -> new FileAuditSink(file, 100).check()).isInstanceOf(java.io.IOException.class);
        assertThatThrownBy(() -> new FileAuditSink(file.resolve("sub"), 100).check()).isInstanceOf(java.io.IOException.class);
    }

    @Test
    void linesAndRotationAtCheckpoints() throws Exception {
        FileAuditSink sink = new FileAuditSink(tmp, 200);
        AuditChain chain = new AuditChain("chain1", serializer, null);
        //past the size: no rotation before a checkpoint
        for (int i = 0; i < 3; i++) {
            sink.write(chain.append(Fixtures.record("a")));
        }
        assertThat(files()).containsExactly("chain1-000001.jsonl");
        sink.write(checkpoint(chain));
        sink.write(chain.append(Fixtures.record("b")));
        assertThat(files()).containsExactly("chain1-000001.jsonl", "chain1-000002.jsonl");

        List<String> first = Files.readAllLines(tmp.resolve("chain1-000001.jsonl"), StandardCharsets.UTF_8);
        assertThat(first).hasSize(4);
        assertThat(first.get(3)).contains("\"type\":\"audit.checkpoint\"");
        assertThat(Files.readString(tmp.resolve("chain1-000001.jsonl"))).endsWith("}\n");

        //below the size: the checkpoint does not rotate
        FileAuditSink large = new FileAuditSink(tmp, 1024 * 1024);
        AuditChain other = new AuditChain("chain2", serializer, null);
        large.write(other.append(Fixtures.record("a")));
        large.write(checkpoint(other));
        large.write(other.append(Fixtures.record("b")));
        large.flush();
        assertThat(files()).contains("chain2-000001.jsonl").doesNotContain("chain2-000002.jsonl");
        assertThat(Files.readAllLines(tmp.resolve("chain2-000001.jsonl"))).hasSize(3);
    }

    @Test
    void newChainNewFileNeverAppending() throws Exception {
        FileAuditSink sink = new FileAuditSink(tmp, 100);
        AuditChain one = new AuditChain("one", serializer, null);
        AuditChain two = new AuditChain("two", serializer, null);
        sink.write(one.append(Fixtures.record("a")));
        sink.write(two.append(Fixtures.record("a")));
        assertThat(files()).containsExactly("one-000001.jsonl", "two-000001.jsonl");

        //flush closes; a later write opens the next segment
        sink.flush();
        sink.write(two.append(Fixtures.record("b")));
        assertThat(files()).containsExactly("one-000001.jsonl", "two-000001.jsonl", "two-000002.jsonl");

        //an existing file is never reused
        Files.writeString(tmp.resolve("three-000001.jsonl"), "old\n");
        AuditChain three = new AuditChain("three", serializer, null);
        assertThatThrownBy(() -> new FileAuditSink(tmp, 100).write(three.append(Fixtures.record("a")))).isInstanceOf(
            FileAlreadyExistsException.class
        );
        assertThat(Files.readString(tmp.resolve("three-000001.jsonl"))).isEqualTo("old\n");
    }
}
