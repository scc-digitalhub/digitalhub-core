/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.sinks;

import it.smartcommunitylabdhub.audit.AuditEntry;
import it.smartcommunitylabdhub.audit.AuditSink;
import it.smartcommunitylabdhub.audit.format.AuditRecordSerializer;
import it.smartcommunitylabdhub.audit.integrity.AuditChain;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.Assert;

/**
 * Append only JSON Lines files, one structured CloudEvent per line. Every file is one segment, named
 * {@code <chainid>-<segment>.jsonl}: rotated only on checkpoints, at the first one after the file passes the
 * configured size. Lines reach the OS on every write, checkpoints are forced to the disk.
 */
@Slf4j
public class FileAuditSink implements AuditSink {

    public static final String SUFFIX = ".jsonl";

    private static final byte[] NEWLINE = { '\n' };

    private final Path directory;
    private final long rotateSize;

    private FileChannel file;
    private String chainid;
    private int segment = 0;
    private long size = 0;
    //the current file took a failed write: replaced at the next one
    private boolean broken = false;

    /**
     * @param rotateSize size in bytes past which the next checkpoint closes the file
     */
    public FileAuditSink(Path directory, long rotateSize) {
        Assert.notNull(directory, "directory is required");
        Assert.isTrue(rotateSize > 0, "rotate size must be positive");
        this.directory = directory;
        this.rotateSize = rotateSize;
    }

    @Override
    public void check() throws IOException {
        Files.createDirectories(directory);
        //a file can be created and opened for append: no record is written
        Path probe = Files.createTempFile(directory, ".check-", ".tmp");
        try (FileChannel ch = FileChannel.open(probe, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            ch.force(false);
        } finally {
            Files.deleteIfExists(probe);
        }
    }

    @Override
    public synchronized void write(AuditEntry entry) throws IOException {
        String chain = entry.attributes().get(AuditRecordSerializer.CHAINID);
        //a failed write may have left a partial line: the damaged file ends there, a new segment starts
        if (file == null || broken || !chain.equals(chainid)) {
            open(chain);
        }

        try {
            ByteBuffer line = ByteBuffer.allocate(entry.json().length + 1).put(entry.json()).put(NEWLINE).flip();
            while (line.hasRemaining()) {
                size += file.write(line);
            }

            if (AuditChain.CHECKPOINT.equals(entry.record().event().getType())) {
                file.force(false);
                if (size >= rotateSize) {
                    close();
                }
            }
        } catch (IOException e) {
            broken = true;
            throw e;
        }
    }

    @Override
    public synchronized void flush() throws IOException {
        close();
    }

    private void open(String chain) throws IOException {
        close();
        if (!chain.equals(chainid)) {
            chainid = chain;
            segment = 0;
        }
        segment++;
        Path path = directory.resolve(String.format("%s-%06d%s", chainid, segment, SUFFIX));
        //never appends to an existing file
        file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        size = 0;
        log.debug("audit segment {} opened", path);
    }

    private void close() throws IOException {
        if (file == null) {
            return;
        }
        try {
            if (!broken) {
                file.force(false);
            }
        } finally {
            try {
                file.close();
            } catch (IOException e) {
                //a broken file is abandoned, whatever its state
                if (!broken) {
                    throw e;
                }
                log.warn("audit segment not closed cleanly: {}", e.getMessage());
            } finally {
                file = null;
                broken = false;
            }
        }
    }
}
