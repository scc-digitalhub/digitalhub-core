/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.listener;

import it.smartcommunitylabdhub.audit.AuditEntry;
import it.smartcommunitylabdhub.audit.AuditRecord;
import it.smartcommunitylabdhub.audit.AuditSender;
import it.smartcommunitylabdhub.audit.AuditSink;
import it.smartcommunitylabdhub.audit.format.AuditRecordSerializer;
import it.smartcommunitylabdhub.audit.integrity.AuditChain;
import it.smartcommunitylabdhub.audit.integrity.CheckpointPayload;
import it.smartcommunitylabdhub.audit.integrity.CheckpointSigner;
import it.smartcommunitylabdhub.audit.publisher.AuditPublisherImpl;
import it.smartcommunitylabdhub.audit.publisher.AuditRecordFactory;
import it.smartcommunitylabdhub.audit.utils.UuidV7;
import it.smartcommunitylabdhub.commons.audit.AuditEvent;
import it.smartcommunitylabdhub.commons.audit.AuditTarget;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.PollableChannel;
import org.springframework.util.Assert;

/**
 * The single consumer of the audit channel: seals records in delivery order (chain), emits checkpoints at a fixed
 * cadence (every N records or every interval, idle included) and hands entries to the sink, at most once.
 *
 * Starts first (the sink check stops a failing startup) and stops last: on stop the publisher keeps accepting for the
 * drain window, so that work still running records its outcome, then it is closed, the chain closed by a last
 * checkpoint and the sink flushed. A record or a checkpoint that fails is logged and skipped: the listener never stops
 * on one. Should it die anyway, the publisher is closed and records are dropped at once.
 */
@Slf4j
public class AuditListener implements SmartLifecycle {

    public static final int PHASE = Integer.MIN_VALUE + 1000;

    //longest wait on the channel, in milliseconds
    private static final long POLL = 250;

    private static final AuditSender SENDER = new AuditSender(
        AuditListener.class.getName(),
        AuditListener.class.getPackageName()
    );

    private final PollableChannel channel;
    private final AuditSink sink;
    private final AuditRecordFactory factory;
    private final AuditRecordSerializer serializer;
    private final CheckpointSigner signer;
    private final AuditPublisherImpl publisher;

    private long every = 1000;
    private long interval = TimeUnit.SECONDS.toNanos(60);
    private long grace = TimeUnit.SECONDS.toNanos(5);
    private long drainTimeout = TimeUnit.SECONDS.toNanos(10);

    //monotonic clock: wall clock jumps never shift the cadence
    private LongSupplier nanos = System::nanoTime;

    private volatile boolean running = false;
    private volatile boolean stopping = false;
    private Thread thread;
    private AuditChain chain;

    public AuditListener(
        PollableChannel channel,
        AuditSink sink,
        AuditRecordFactory factory,
        AuditRecordSerializer serializer,
        @Nullable CheckpointSigner signer,
        @Nullable AuditPublisherImpl publisher
    ) {
        Assert.notNull(channel, "channel is required");
        Assert.notNull(sink, "sink is required");
        Assert.notNull(factory, "factory is required");
        Assert.notNull(serializer, "serializer is required");
        this.channel = channel;
        this.sink = sink;
        this.factory = factory;
        this.serializer = serializer;
        this.signer = signer;
        this.publisher = publisher;
    }

    public void setCheckpointEvery(long every) {
        Assert.isTrue(every > 0, "checkpoint-every must be positive");
        this.every = every;
    }

    public void setCheckpointInterval(Duration interval) {
        Assert.isTrue(interval != null && !interval.isNegative() && !interval.isZero(), "checkpoint-interval must be positive");
        this.interval = interval.toNanos();
    }

    public void setCheckpointGrace(Duration grace) {
        Assert.isTrue(grace != null && !grace.isNegative(), "checkpoint-grace can not be negative");
        this.grace = grace.toNanos();
    }

    public void setDrainTimeout(Duration drainTimeout) {
        Assert.isTrue(drainTimeout != null && !drainTimeout.isNegative(), "drain-timeout can not be negative");
        this.drainTimeout = drainTimeout.toNanos();
    }

    public void setNanos(LongSupplier nanos) {
        Assert.notNull(nanos, "clock is required");
        this.nanos = nanos;
    }

    @Nullable
    public String getChainId() {
        return chain != null ? chain.getChainId() : null;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }

        try {
            sink.check();
        } catch (Exception e) {
            throw new IllegalStateException("audit sink check failed: " + e.getMessage(), e);
        }
        if (signer == null) {
            log.warn("audit checkpoints are NOT signed: no audit keystore configured (audit.integrity.keystore)");
        }

        chain = new AuditChain(UuidV7.next().toString(), serializer, signer);
        log.info("audit trail started, chain {}", chain.getChainId());

        stopping = false;
        running = true;
        thread = new Thread(this::run, "audit-listener");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }

        //the publisher stays open for the drain window: work still running records its outcome
        stopping = true;
        try {
            thread.join(TimeUnit.NANOSECONDS.toMillis(drainTimeout) + POLL + 5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (thread.isAlive()) {
            log.error("audit listener did not stop in time: chain {} not closed", chain.getChainId());
        }
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }

    private void run() {
        long last = nanos.getAsLong();
        try {
            while (!stopping) {
                long wait = last + interval - nanos.getAsLong();
                //short waits: a stop is seen without interrupting the thread (an interrupt closes file channels)
                Message<?> message = channel.receive(Math.min(POLL, Math.max(1, TimeUnit.NANOSECONDS.toMillis(wait))));
                if (message != null) {
                    handle(message.getPayload());
                }
                if (chain.getSince() >= every || nanos.getAsLong() - last >= interval) {
                    last = checkpoint(false, last);
                }
            }

            //the drain window (wall clock): the publisher keeps accepting, so that work still running in the pools
            //(effects, detached executions, stopped after the lifecycle) records its outcome
            long end = System.nanoTime() + drainTimeout;
            long remaining;
            while ((remaining = end - System.nanoTime()) > 0) {
                Message<?> message = channel.receive(
                    Math.min(POLL, Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)))
                );
                if (message != null) {
                    handle(message.getPayload());
                }
                if (chain.getSince() >= every) {
                    last = checkpoint(false, last);
                }
            }

            //then nothing more is accepted: what is still queued is dropped, the chain closed
            if (publisher != null) {
                publisher.close();
            }
            long dropped = 0;
            while (channel.receive(0) != null) {
                dropped++;
            }
            if (dropped > 0) {
                log.error("audit records dropped at shutdown: {} left after the drain timeout", dropped);
            }

            checkpoint(true, last);
            try {
                sink.flush();
            } catch (Exception e) {
                log.error("audit sink flush failed: {}", e.getMessage());
            }
            log.info("audit trail stopped, chain {} closed with {} records", chain.getChainId(), chain.getRecords());
        } catch (Throwable e) {
            //a dead listener: records are dropped at once by the publisher, never waited for
            if (publisher != null) {
                publisher.close();
            }
            log.error("audit listener failed, chain {} not closed: {}", chain.getChainId(), e.getMessage(), e);
        }
    }

    /**
     * Seal and write one record: a record that can not be sealed is logged and skipped, the listener goes on
     */
    private void handle(Object payload) {
        if (!(payload instanceof AuditRecord record)) {
            log.error("unexpected audit message {}", payload != null ? payload.getClass().getName() : null);
            return;
        }

        AuditEntry entry;
        try {
            entry = chain.append(record);
        } catch (IllegalArgumentException e) {
            log.error(
                "audit record {} {} from {} rejected: {}",
                record.id(),
                record.event().getType(),
                record.sender().className(),
                e.getMessage()
            );
            return;
        } catch (RuntimeException e) {
            log.error(
                "audit record {} {} from {} lost: {}",
                record.id(),
                record.event().getType(),
                record.sender().className(),
                e.getMessage(),
                e
            );
            return;
        }
        write(entry);
    }

    /**
     * Emit a checkpoint: a checkpoint that can not be emitted (ex. signing) is logged and attempted again at the next
     * cadence, the listener goes on
     */
    private long checkpoint(boolean closing, long last) {
        long now = nanos.getAsLong();
        long gap = now - last;
        if (gap > interval + grace) {
            log.warn(
                "audit checkpoint late by {} ms (interval {} ms): chain {}",
                TimeUnit.NANOSECONDS.toMillis(gap - interval),
                TimeUnit.NANOSECONDS.toMillis(interval),
                chain.getChainId()
            );
        }

        try {
            AuditRecord record = factory.system(
                new AuditEvent<>(
                    AuditChain.CHECKPOINT,
                    new AuditTarget<>(AuditRecord.class, chain.getChainId()),
                    "ok",
                    new CheckpointPayload(chain.getRecords(), chain.getSince(), closing)
                ),
                SENDER
            );
            write(chain.checkpoint(record));
        } catch (RuntimeException e) {
            log.error("audit checkpoint not emitted, chain {}: {}", chain.getChainId(), e.getMessage(), e);
        }
        return now;
    }

    private void write(AuditEntry entry) {
        try {
            sink.write(entry);
        } catch (Exception e) {
            log.error(
                "audit record {} {} lost: sink failed: {}",
                entry.record().id(),
                entry.record().event().getType(),
                e.getMessage()
            );
        }
    }
}
