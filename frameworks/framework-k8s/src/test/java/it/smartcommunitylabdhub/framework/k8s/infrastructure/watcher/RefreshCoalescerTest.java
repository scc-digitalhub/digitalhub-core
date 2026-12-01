/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.framework.k8s.infrastructure.watcher;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Refreshes run at the end of a burst, once per key at a time, again when signaled meanwhile, retried
 * when busy, and never later than the max delay under a constant stream of signals
 */
class RefreshCoalescerTest {

    private static final Duration QUIET = Duration.ofMillis(100);
    private static final Duration MAX = Duration.ofMillis(400);

    private ScheduledExecutorService scheduler;
    private RefreshCoalescer coalescer;

    @BeforeEach
    void setUp() {
        scheduler = Executors.newScheduledThreadPool(2);
        coalescer = new RefreshCoalescer(scheduler, QUIET, MAX);
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdownNow();
    }

    @Test
    void burstRefreshesOnceAtTheEnd() throws Exception {
        AtomicInteger runs = new AtomicInteger();

        for (int i = 0; i < 20; i++) {
            coalescer.signal("r1", () -> {
                runs.incrementAndGet();
                return true;
            });
        }

        //nothing during the quiet delay
        assertThat(runs.get()).isZero();

        await(() -> coalescer.size() == 0);
        assertThat(runs.get()).isEqualTo(1);
    }

    @Test
    void keysAreIndependent() throws Exception {
        AtomicInteger runs = new AtomicInteger();

        coalescer.signal("r1", () -> runs.incrementAndGet() > 0);
        coalescer.signal("r2", () -> runs.incrementAndGet() > 0);

        await(() -> coalescer.size() == 0);
        assertThat(runs.get()).isEqualTo(2);
    }

    @Test
    void signalDuringRefreshRefreshesOnceMore() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        coalescer.signal("r1", () -> {
            runs.incrementAndGet();
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return true;
        });

        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        //signals while running: one more refresh, after this one
        AtomicInteger again = new AtomicInteger();
        for (int i = 0; i < 5; i++) {
            coalescer.signal("r1", () -> {
                again.incrementAndGet();
                return true;
            });
        }
        assertThat(again.get()).isZero();

        release.countDown();

        await(() -> coalescer.size() == 0);
        assertThat(runs.get()).isEqualTo(1);
        assertThat(again.get()).isEqualTo(1);
    }

    @Test
    void busyIsRetried() throws Exception {
        AtomicInteger attempts = new AtomicInteger();

        //busy twice, then runs
        coalescer.signal("r1", () -> attempts.incrementAndGet() > 2);

        await(() -> coalescer.size() == 0);
        assertThat(attempts.get()).isEqualTo(3);
    }

    @Test
    void constantStreamRefreshesWithinMaxDelay() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        long start = System.currentTimeMillis();
        long[] first = { 0 };

        //a signal every 20ms (well below the quiet delay) for 1s
        while (System.currentTimeMillis() - start < 1000) {
            coalescer.signal("r1", () -> {
                if (runs.incrementAndGet() == 1) {
                    first[0] = System.currentTimeMillis();
                }
                return true;
            });
            Thread.sleep(20);
        }

        //refreshed during the stream, not only at its end
        assertThat(runs.get()).isGreaterThanOrEqualTo(2);
        assertThat(first[0] - start).isLessThan(MAX.toMillis() + 200);

        await(() -> coalescer.size() == 0);
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("condition not met in time");
            }
            Thread.sleep(10);
        }
    }
}
