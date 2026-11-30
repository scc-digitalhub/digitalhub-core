/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.framework.k8s.listeners;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import it.smartcommunitylabdhub.commons.infrastructure.RunnableAction;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;
import it.smartcommunitylabdhub.framework.k8s.exceptions.K8sFrameworkException;
import it.smartcommunitylabdhub.framework.k8s.infrastructure.k8s.K8sJobFramework;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sJobRunnable;
import it.smartcommunitylabdhub.framework.k8s.runnables.RunnableEventPublisher;
import it.smartcommunitylabdhub.lifecycle.locks.EntityLockManager.EntityLock;
import it.smartcommunitylabdhub.lifecycle.locks.LocalEntityLockManager;
import it.smartcommunitylabdhub.runtimes.events.RunnableChangedEvent;
import it.smartcommunitylabdhub.runtimes.operations.InMemoryRunnableOperationRegistry;
import it.smartcommunitylabdhub.runtimes.store.RunnableStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.core.ResolvableType;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;

/**
 * Listeners are actors: they perform the command of the envelope (never the runnable state), write only
 * outcomes, keep one pending command per runnable (latest wins, DELETE is terminal), retry server errors
 * until the timeout, fail on anything else or when the turn is not available, resume open commands.
 */
class K8sRunnableListenerTest {

    private final Map<String, K8sJobRunnable> stored = new ConcurrentHashMap<>();
    private final List<RunnableChangedEvent<?>> events = new CopyOnWriteArrayList<>();

    private K8sJobFramework framework;
    private RunnableStore<K8sJobRunnable> store;
    private InMemoryRunnableOperationRegistry registry;
    private ScheduledExecutorService scheduler;
    private K8sJobListener listener;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        stored.clear();
        events.clear();

        framework = mock(K8sJobFramework.class);

        store = mock(RunnableStore.class);
        when(store.getResolvableType()).thenReturn(ResolvableType.forClass(K8sJobRunnable.class));
        when(store.find(anyString())).thenAnswer(i -> stored.get((String) i.getArgument(0)));
        doAnswer(i -> stored.put(i.getArgument(0), i.getArgument(1))).when(store).store(anyString(), any());
        doAnswer(i -> stored.remove((String) i.getArgument(0))).when(store).remove(anyString());

        registry = new InMemoryRunnableOperationRegistry();
        scheduler = Executors.newSingleThreadScheduledExecutor();

        listener = new K8sJobListener(framework, store);
        listener.setRegistry(registry);
        listener.setLockManager(new LocalEntityLockManager());
        listener.setScheduler(scheduler);
        listener.setBaseDelay(Duration.ZERO);
        listener.setMaxDelay(Duration.ZERO);
        listener.setTimeout(Duration.ofHours(1));
        listener.setEventPublisher(
            new RunnableEventPublisher(
                new MessageChannel() {
                    @Override
                    public boolean send(Message<?> message, long timeout) {
                        events.add((RunnableChangedEvent<?>) message.getPayload());
                        return true;
                    }
                }
            )
        );
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdownNow();
    }

    private static K8sJobRunnable runnable(String state, String runtime) {
        return K8sJobRunnable.builder().id("r1").project("prj").runtime(runtime).state(state).build();
    }

    private static K8sJobRunnable outcome(K8sJobRunnable runnable, String state) {
        runnable.setState(state);
        return runnable;
    }

    private void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("condition not met in time");
            }
            Thread.sleep(10);
        }
    }

    @Test
    void runPerformsTheCommandAndStoresTheOutcome() throws Exception {
        when(framework.run(any())).thenAnswer(i -> outcome(i.getArgument(0), "PENDING"));

        //the transported state is not a command: the action is
        listener.listen(RunnableOperation.of(RunnableAction.RUN, runnable("READY", "transported")));

        verify(framework).run(any());
        assertThat(stored.get("r1").getState()).isEqualTo("PENDING");
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getState()).isEqualTo("PENDING");
        assertThat(events.get(0).getPreviousState()).isNull();
        assertThat(registry.isPending("r1")).isFalse();
    }

    @Test
    void runOnALiveRunnableIsDone() throws Exception {
        stored.put("r1", runnable("RUNNING", "stored"));

        listener.listen(RunnableOperation.of(RunnableAction.RUN, runnable("READY", "transported")));

        verify(framework, never()).run(any());
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getState()).isEqualTo("RUNNING");
    }

    @Test
    void stopActsOnTheStoredRunnable() throws Exception {
        stored.put("r1", runnable("RUNNING", "stored"));
        AtomicReference<String> target = new AtomicReference<>();
        when(framework.stop(any())).thenAnswer(i -> {
            K8sJobRunnable r = i.getArgument(0);
            target.set(r.getRuntime());
            return outcome(r, "STOPPED");
        });

        listener.listen(RunnableOperation.of(RunnableAction.STOP, runnable("STOP", "transported")));

        assertThat(target.get()).isEqualTo("stored");
        //STOPPED is final: removed from the store, published with the previously stored state
        assertThat(stored).doesNotContainKey("r1");
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getState()).isEqualTo("STOPPED");
        assertThat(events.get(0).getPreviousState()).isEqualTo("RUNNING");
    }

    @Test
    void nothingIsWrittenInFlight() throws Exception {
        AtomicReference<K8sJobRunnable> duringDelete = new AtomicReference<>();
        when(framework.delete(any())).thenAnswer(i -> {
            duringDelete.set(stored.get("r1"));
            return outcome(i.getArgument(0), "DELETING");
        });

        //nothing stored: the transported runnable is the fallback
        listener.listen(RunnableOperation.of(RunnableAction.DELETE, runnable("DELETING", "transported")));

        assertThat(duringDelete.get()).isNull();
        assertThat(stored.get("r1").getState()).isEqualTo("DELETING");
    }

    @Test
    void deleteIsTerminal() throws Exception {
        registry.put(RunnableOperation.of(RunnableAction.DELETE, runnable("DELETING", "transported")));

        listener.listen(RunnableOperation.of(RunnableAction.STOP, runnable("STOP", "transported")));

        verify(framework, never()).stop(any());
        assertThat(registry.get("r1").operation().getAction()).isEqualTo(RunnableAction.DELETE);
    }

    @Test
    void newCommandReplacesThePendingOne() throws Exception {
        registry.put(RunnableOperation.of(RunnableAction.STOP, runnable("STOP", "transported")));
        when(framework.delete(any())).thenAnswer(i -> outcome(i.getArgument(0), "DELETING"));

        listener.listen(RunnableOperation.of(RunnableAction.DELETE, runnable("DELETING", "transported")));

        verify(framework, never()).stop(any());
        verify(framework).delete(any());
        assertThat(registry.isPending("r1")).isFalse();
    }

    @Test
    void serverErrorsAreRetried() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        when(framework.delete(any())).thenAnswer(i -> {
            if (calls.incrementAndGet() == 1) {
                throw new K8sFrameworkException("unavailable", null, 503);
            }
            return outcome(i.getArgument(0), "DELETING");
        });

        listener.listen(RunnableOperation.of(RunnableAction.DELETE, runnable("DELETING", "transported")));

        await(() -> !events.isEmpty());
        assertThat(calls.get()).isEqualTo(2);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getState()).isEqualTo("DELETING");
        assertThat(registry.isPending("r1")).isFalse();
    }

    @Test
    void clientErrorsFailNow() throws Exception {
        when(framework.run(any())).thenThrow(new K8sFrameworkException("invalid", "spec.ports: Required value", 422));

        listener.listen(RunnableOperation.of(RunnableAction.RUN, runnable("READY", "transported")));

        verify(framework, times(1)).run(any());
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getState()).isEqualTo("ERROR");
        assertThat(registry.isPending("r1")).isFalse();
        assertThat(stored).doesNotContainKey("r1");
    }

    @Test
    void retriesStopAtTheTimeout() throws Exception {
        listener.setTimeout(Duration.ZERO);
        when(framework.delete(any())).thenThrow(new K8sFrameworkException("unavailable", null, 503));

        listener.listen(RunnableOperation.of(RunnableAction.DELETE, runnable("DELETING", "transported")));

        Thread.sleep(100);
        verify(framework, times(1)).delete(any());
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getState()).isEqualTo("ERROR");
        assertThat(registry.isPending("r1")).isFalse();
    }

    @Test
    void unavailableTurnFails() throws Exception {
        LocalEntityLockManager locks = new LocalEntityLockManager(Duration.ofMillis(50));
        listener.setLockManager(locks);

        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            try (EntityLock lock = locks.acquire(K8sJobRunnable.class, "r1")) {
                held.countDown();
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        holder.start();
        assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();

        try {
            listener.listen(RunnableOperation.of(RunnableAction.STOP, runnable("STOP", "transported")));
        } finally {
            release.countDown();
            holder.join();
        }

        verify(framework, never()).stop(any());
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getState()).isEqualTo("ERROR");
        assertThat(registry.isPending("r1")).isFalse();
    }

    @Test
    void openCommandsArePerformedAgainOnStartup() throws Exception {
        //left open by a previous execution
        registry.put(RunnableOperation.of(RunnableAction.DELETE, runnable("DELETING", "transported")));
        when(framework.delete(any())).thenAnswer(i -> outcome(i.getArgument(0), "DELETING"));

        listener.onApplicationEvent(mock(ApplicationReadyEvent.class));

        await(() -> !events.isEmpty());
        verify(framework).delete(any());
        assertThat(registry.isPending("r1")).isFalse();
    }
}
