/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.framework.k8s.infrastructure.watcher;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.Assert;

/**
 * Coalesce refresh requests per key, running the refresh at the END of a burst.
 *
 * A signal schedules the refresh after a quiet delay, pushed back by further signals up to a max delay
 * from the first pending one. Signals received while the refresh runs schedule one more refresh after
 * it. A refresh which could not run (the action returns false, ex. busy) is retried after the quiet
 * delay. At most one refresh per key runs at any time.
 */
@Slf4j
public class RefreshCoalescer {

    private final ScheduledExecutorService scheduler;
    private final long quiet;
    private final long max;

    //guarded by this
    private final Map<String, Entry> entries = new HashMap<>();

    public RefreshCoalescer(
        @NotNull ScheduledExecutorService scheduler,
        @NotNull Duration quietDelay,
        @NotNull Duration maxDelay
    ) {
        Assert.notNull(scheduler, "scheduler is required");
        Assert.isTrue(!quietDelay.isNegative(), "quiet delay can not be negative");
        Assert.isTrue(maxDelay.compareTo(quietDelay) >= 0, "max delay can not be lower than quiet delay");

        this.scheduler = scheduler;
        this.quiet = quietDelay.toMillis();
        this.max = maxDelay.toMillis();
    }

    /**
     * Request a refresh for the key. The action returns false when it could not run (to retry).
     */
    public void signal(@NotNull String key, @NotNull BooleanSupplier action) {
        long now = System.currentTimeMillis();

        synchronized (this) {
            Entry entry = entries.computeIfAbsent(key, k -> new Entry(now));
            //the latest action wins
            entry.action = action;

            if (entry.running) {
                //refresh in progress: one more after it
                entry.dirty = true;
                return;
            }

            //trailing: push back, never beyond the max delay from the first pending signal
            schedule(key, entry, Math.min(now + quiet, entry.first + max) - now);
        }
    }

    /**
     * Number of keys with a pending or running refresh
     */
    public synchronized int size() {
        return entries.size();
    }

    //called holding the lock
    private void schedule(String key, Entry entry, long delay) {
        if (entry.future != null) {
            entry.future.cancel(false);
        }

        long generation = ++entry.generation;
        try {
            entry.future = scheduler.schedule(() -> run(key, generation), Math.max(0, delay), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            //shutting down
            log.debug("unable to schedule refresh for {}: {}", key, e.getMessage());
            entries.remove(key);
        }
    }

    private void run(String key, long generation) {
        BooleanSupplier action;
        synchronized (this) {
            Entry entry = entries.get(key);
            if (entry == null || entry.generation != generation || entry.running) {
                //superseded
                return;
            }

            entry.running = true;
            entry.dirty = false;
            entry.future = null;
            action = entry.action;
        }

        boolean ran = true;
        try {
            ran = action.getAsBoolean();
        } catch (RuntimeException e) {
            log.error("error refreshing {}: {}", key, e.getMessage());
        }

        long now = System.currentTimeMillis();
        synchronized (this) {
            Entry entry = entries.get(key);
            if (entry == null) {
                return;
            }

            entry.running = false;
            if (!ran || entry.dirty) {
                //busy, or changed meanwhile: again after the quiet delay
                entry.dirty = false;
                entry.first = now;
                schedule(key, entry, quiet);
            } else {
                entries.remove(key);
            }
        }
    }

    private static final class Entry {

        private long first;
        private long generation = 0;
        private boolean running = false;
        private boolean dirty = false;
        private BooleanSupplier action;
        private ScheduledFuture<?> future;

        private Entry(long first) {
            this.first = first;
        }
    }
}
