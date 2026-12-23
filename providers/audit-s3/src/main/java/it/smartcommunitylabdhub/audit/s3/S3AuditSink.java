/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.s3;

import it.smartcommunitylabdhub.audit.AuditEntry;
import it.smartcommunitylabdhub.audit.AuditSink;
import it.smartcommunitylabdhub.audit.format.AuditRecordSerializer;
import it.smartcommunitylabdhub.audit.integrity.AuditChain;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.zip.GZIPOutputStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * One gzip JSON Lines object per checkpoint segment, as the lines of the file sink:
 * {@code <prefix><yyyy>/<mm>/<dd>/<chainid>-<segment>.jsonl.gz}, the date of the closing checkpoint (UTC). Records
 * wait in memory until the checkpoint that closes their segment: a crash loses at most one checkpoint interval.
 * Failed uploads are kept and retried at the next checkpoint (same key, same content), up to a bound. Objects are
 * written with PutObject only: the bucket should use Object Lock, so that no key can be overwritten for good.
 */
@Slf4j
public class S3AuditSink implements AuditSink {

    public static final String SUFFIX = ".jsonl.gz";
    public static final String CONTENT_TYPE = "application/gzip";
    public static final String CHECK = ".check";
    //segments kept for retry: past it, the oldest is dropped
    public static final int MAX_PENDING = 10;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy/MM/dd").withZone(ZoneOffset.UTC);

    private record Segment(String key, byte[] content, int records) {}

    private final S3Client client;
    private final String bucket;
    private final String prefix;

    private final Deque<Segment> pending = new ArrayDeque<>();

    private String chainid;
    private int segment = 0;
    private ByteArrayOutputStream buffer;
    private GZIPOutputStream gzip;
    private int records = 0;

    public S3AuditSink(S3Client client, String bucket, String prefix) {
        Assert.notNull(client, "client is required");
        Assert.isTrue(StringUtils.hasText(bucket), "bucket is required");
        this.client = client;
        this.bucket = bucket;
        this.prefix = prefix != null ? prefix : "";
    }

    /**
     * Writes the empty marker object: PutObject is the only permission of the audit credentials
     */
    @Override
    public void check() throws Exception {
        client.putObject(
            PutObjectRequest.builder().bucket(bucket).key(prefix + CHECK).contentType("text/plain").build(),
            RequestBody.empty()
        );
        log.info("audit s3 sink ready: bucket {} prefix {}", bucket, prefix);
    }

    @Override
    public synchronized void write(AuditEntry entry) throws Exception {
        String chain = entry.attributes().get(AuditRecordSerializer.CHAINID);
        if (gzip == null) {
            open(chain);
        }

        gzip.write(entry.json());
        gzip.write('\n');
        records++;

        //a checkpoint closes the segment: one object each
        if (AuditChain.CHECKPOINT.equals(entry.record().event().getType())) {
            close(entry.record().timestamp());
            upload();
        }
    }

    /**
     * Uploads what is left (the segment of the closing checkpoint), then closes the client
     */
    @Override
    public synchronized void flush() throws Exception {
        if (gzip != null && records > 0) {
            //records after the last checkpoint: should not happen, the closing checkpoint ends the chain
            close(Instant.now());
        }
        upload();
        if (!pending.isEmpty()) {
            log.error("audit s3 sink: {} segments not uploaded at shutdown, lost", pending.size());
            pending.forEach(s -> log.error("audit segment {} with {} records lost", s.key(), s.records()));
        }
        client.close();
    }

    private void open(String chain) throws IOException {
        if (chainid == null || !chainid.equals(chain)) {
            chainid = chain;
            segment = 0;
        }
        segment++;
        buffer = new ByteArrayOutputStream(64 * 1024);
        gzip = new GZIPOutputStream(buffer);
        records = 0;
    }

    private void close(Instant time) throws IOException {
        gzip.close();
        String key = prefix + DAY.format(time) + "/" + String.format("%s-%06d%s", chainid, segment, SUFFIX);
        pending.addLast(new Segment(key, buffer.toByteArray(), records));
        gzip = null;
        buffer = null;
        records = 0;

        while (pending.size() > MAX_PENDING) {
            Segment dropped = pending.removeFirst();
            log.error("audit segment {} with {} records not uploaded after retries, lost", dropped.key(), dropped.records());
        }
    }

    /**
     * Oldest first, stops at the first failure: the rest waits for the next checkpoint
     */
    private void upload() {
        while (!pending.isEmpty()) {
            Segment s = pending.peekFirst();
            try {
                client.putObject(
                    PutObjectRequest.builder().bucket(bucket).key(s.key()).contentType(CONTENT_TYPE).build(),
                    RequestBody.fromBytes(s.content())
                );
                pending.removeFirst();
                log.debug("audit segment {} uploaded ({} records)", s.key(), s.records());
            } catch (RuntimeException e) {
                log.error("audit segment {} not uploaded, retry at the next checkpoint: {}", s.key(), e.getMessage());
                return;
            }
        }
    }
}
