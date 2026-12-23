/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

/*
 * Copyright 2025 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package it.smartcommunitylabdhub.framework.k8s.listeners;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import it.smartcommunitylabdhub.commons.exceptions.FrameworkException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableAction;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;
import it.smartcommunitylabdhub.framework.k8s.exceptions.K8sFrameworkException;
import it.smartcommunitylabdhub.framework.k8s.infrastructure.k8s.K8sBaseFramework;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnable;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnableState;
import it.smartcommunitylabdhub.framework.k8s.runnables.RunnableEventPublisher;
import it.smartcommunitylabdhub.lifecycle.locks.EntityLockException;
import it.smartcommunitylabdhub.lifecycle.locks.EntityLockManager;
import it.smartcommunitylabdhub.lifecycle.locks.EntityLockManager.EntityLock;
import it.smartcommunitylabdhub.lifecycle.locks.LocalEntityLockManager;
import it.smartcommunitylabdhub.runtimes.events.RunnableChangedEvent;
import it.smartcommunitylabdhub.runtimes.events.RunnableListener;
import it.smartcommunitylabdhub.runtimes.operations.InMemoryRunnableOperationRegistry;
import it.smartcommunitylabdhub.runtimes.operations.RunnableOperationEntry;
import it.smartcommunitylabdhub.runtimes.operations.RunnableOperationRegistry;
import it.smartcommunitylabdhub.runtimes.store.RunnableStore;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.ResolvableType;
import org.springframework.core.ResolvableTypeProvider;
import org.springframework.util.Assert;

/**
 * Actor for the commands on a runnable type: performs the operation with the framework, stores the
 * outcome and publishes it.
 *
 * - the command is the action of the envelope, never the runnable state: RUN uses the transported
 *   definition, STOP/RESUME/DELETE act on the stored runnable (the transported one as fallback);
 * - nothing is written in flight: the runnable store only receives outcomes, after acting;
 * - commands are recorded in a durable log (one per runnable, the latest replaces the previous one,
 *   DELETE is terminal) and closed with the outcome; failures retryable by HTTP status (5xx, 429) are
 *   performed again with backoff until a timeout, open entries are performed again after a restart;
 * - listeners never skip: they wait for the runnable turn or fail.
 */
@Slf4j
public abstract class K8sRunnableListener<R extends K8sRunnable>
    implements RunnableListener<R>, ResolvableTypeProvider, ApplicationListener<ApplicationReadyEvent> {

    //shared timer for retries: the work runs on virtual threads
    private static final ScheduledExecutorService SHARED_SCHEDULER = Executors.newSingleThreadScheduledExecutor(
        new java.util.concurrent.ThreadFactory() {
            private final AtomicInteger counter = new AtomicInteger();

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r);
                t.setName("runnable-retry-" + counter.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        }
    );

    private final Class<R> clazz;

    private final K8sBaseFramework<R, ?> k8sFramework;

    private final RunnableStore<R> runnableStore;

    private RunnableEventPublisher eventPublisher;

    //per-runnable turn, shared with the monitor (keyed by runnable type + id)
    private EntityLockManager lockManager = LocalEntityLockManager.shared();

    //durable log of the commands in progress
    private RunnableOperationRegistry registry = InMemoryRunnableOperationRegistry.shared();

    private ScheduledExecutorService scheduler = SHARED_SCHEDULER;

    //retries continue the observation (trace) of their command, replayed commands start their own
    private ObservationRegistry observationRegistry = ObservationRegistry.NOOP;

    private Duration timeout = Duration.ofHours(12);
    private Duration baseDelay = Duration.ofSeconds(1);
    private Duration maxDelay = Duration.ofHours(1);

    @SuppressWarnings("unchecked")
    protected K8sRunnableListener(K8sBaseFramework<R, ?> k8sFramework, RunnableStore<R> runnableStore) {
        Assert.notNull(k8sFramework, "k8sFramework can not be null");
        Assert.notNull(runnableStore, "runnableStore can not be null");

        this.k8sFramework = k8sFramework;
        this.runnableStore = runnableStore;

        this.clazz = (Class<R>) runnableStore.getResolvableType().resolve();
        log.debug("started listener for {} with framework {}", clazz.getName(), k8sFramework.getClass().getName());
    }

    @Autowired(required = false)
    public void setObservationRegistry(ObservationRegistry observationRegistry) {
        if (observationRegistry != null) {
            this.observationRegistry = observationRegistry;
        }
    }

    @Autowired(required = false)
    public void setLockManager(EntityLockManager lockManager) {
        if (lockManager != null) {
            this.lockManager = lockManager;
        }
    }

    @Autowired
    public void setEventPublisher(RunnableEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Autowired(required = false)
    public void setRegistry(RunnableOperationRegistry registry) {
        if (registry != null) {
            this.registry = registry;
        }
    }

    public void setScheduler(@NotNull ScheduledExecutorService scheduler) {
        Assert.notNull(scheduler, "scheduler can not be null");
        this.scheduler = scheduler;
    }

    @Autowired
    public void setTimeout(@Value("${kubernetes.commands.timeout:12h}") Duration timeout) {
        Assert.isTrue(timeout != null && !timeout.isNegative(), "timeout can not be negative");
        this.timeout = timeout;
    }

    @Autowired
    public void setBaseDelay(@Value("${kubernetes.commands.base-delay:1s}") Duration baseDelay) {
        Assert.isTrue(baseDelay != null && !baseDelay.isNegative(), "base delay can not be negative");
        this.baseDelay = baseDelay;
    }

    @Autowired
    public void setMaxDelay(@Value("${kubernetes.commands.max-delay:1h}") Duration maxDelay) {
        Assert.isTrue(maxDelay != null && !maxDelay.isNegative(), "max delay can not be negative");
        this.maxDelay = maxDelay;
    }

    /*
     * Commands
     */

    @Override
    public void listen(RunnableOperation<R> operation) {
        if (operation == null || operation.getRunnable() == null || operation.getAction() == null) {
            return;
        }

        String id = operation.getId();
        Assert.hasText(id, "runnable id can not be null or empty");
        log.info("Receive {} for runnable {} {}", operation.getAction(), clazz.getSimpleName(), id);

        if (log.isTraceEnabled()) {
            log.trace("operation: {}", operation);
        }

        //DELETE is terminal: only another DELETE replaces it
        RunnableOperationEntry pending = registry.get(id);
        if (
            pending != null &&
            RunnableAction.DELETE == pending.operation().getAction() &&
            RunnableAction.DELETE != operation.getAction()
        ) {
            log.warn("runnable {} {} has a pending DELETE, ignore {}", clazz.getSimpleName(), id, operation.getAction());
            return;
        }

        //record the command: the latest replaces the pending one
        RunnableOperationEntry entry = registry.put(operation);
        execute(entry);
    }

    /**
     * Recovery: commands left open (ex. restart) are performed again
     */
    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        registry
            .list()
            .stream()
            .filter(e -> clazz.isInstance(e.operation().getRunnable()))
            .forEach(e -> {
                log.info("resume {} for runnable {} {}", e.operation().getAction(), clazz.getSimpleName(), e.id());
                schedule(e, baseDelay);
            });
    }

    /**
     * Perform the command of the entry within the runnable turn, then store and publish the outcome
     */
    @SuppressWarnings("unchecked")
    protected void execute(RunnableOperationEntry entry) {
        String id = entry.id();
        RunnableOperation<R> operation = (RunnableOperation<R>) entry.operation();
        RunnableAction action = operation.getAction();

        EntityLock lock;
        try {
            lock = lockManager.acquire(clazz, id);
        } catch (EntityLockException e) {
            //never skip a command: fail
            log.error("unable to acquire turn for {} on runnable {} {}: {}", action, clazz.getSimpleName(), id, e.getMessage());
            registry.remove(id, entry.operationId());
            publish(failed(operation.getRunnable(), "unable to acquire runnable turn for " + action), null);
            return;
        }

        try {
            R outcome = null;
            String previousState = null;

            //replaced (or closed) while waiting for the turn
            RunnableOperationEntry current = registry.attempt(id, entry.operationId());
            if (current == null) {
                log.debug("{} on runnable {} {} superseded, skip", action, clazz.getSimpleName(), id);
                return;
            }

            R stored = find(id);
            previousState = stored != null ? stored.getState() : null;

            try {
                outcome = perform(action, operation.getRunnable(), stored);
            } catch (K8sFrameworkException e) {
                if (retryable(e) && !expired(current)) {
                    Duration delay = backoff(current.attempts());
                    log.warn(
                        "error performing {} on runnable {} {}, retry in {}: {}",
                        action,
                        clazz.getSimpleName(),
                        id,
                        delay,
                        e.getMessage()
                    );
                    schedule(current, delay);
                    return;
                }

                log.error("error performing {} on runnable {} {}: {}", action, clazz.getSimpleName(), id, e.getMessage());
                outcome = failed(target(operation.getRunnable(), stored), e.toError());
            } catch (FrameworkException | RuntimeException e) {
                log.error("error performing {} on runnable {} {}: {}", action, clazz.getSimpleName(), id, e.getMessage());
                outcome = failed(target(operation.getRunnable(), stored), String.valueOf(e.getMessage()));
            }

            if (outcome != null) {
                //sanity check: id and framework can not change
                if (!id.equals(outcome.getId()) || !operation.getRunnable().getFramework().equals(outcome.getFramework())) {
                    outcome = failed(target(operation.getRunnable(), stored), "id or framework mismatch");
                }

                //the outcome only, after acting
                save(outcome);
            }

            registry.remove(id, entry.operationId());

            //within the turn: observations of the same runnable never overtake the outcome
            if (outcome != null) {
                log.debug("Publish runnable {} {} after {}", clazz.getSimpleName(), id, action);
                publish(outcome, previousState);
            }
        } finally {
            lock.close();
        }
    }

    /**
     * Perform the action with the framework: returns the outcome
     */
    protected R perform(RunnableAction action, R transported, @Nullable R stored) throws FrameworkException {
        return switch (action) {
            case RUN -> {
                if (stored != null && !stored.isFinal()) {
                    //already performed: the runnable lives, nothing to create
                    log.debug("runnable {} {} already present, RUN done", clazz.getSimpleName(), transported.getId());
                    yield stored;
                }

                //the transported runnable is the wanted definition
                transported.setMessage(null);
                yield k8sFramework.run(transported);
            }
            case STOP -> k8sFramework.stop(clean(target(transported, stored)));
            case RESUME -> k8sFramework.resume(clean(target(transported, stored)));
            case DELETE -> k8sFramework.delete(clean(target(transported, stored)));
        };
    }

    /*
     * Helpers
     */

    //act on the stored runnable, the transported one as fallback
    private R target(R transported, @Nullable R stored) {
        return stored != null ? stored : transported;
    }

    private R clean(R runnable) {
        //sanity check: reset left-over messages
        runnable.setMessage(null);
        return runnable;
    }

    private R failed(R runnable, String error) {
        runnable.setState(K8sRunnableState.ERROR.name());
        runnable.setError(error);
        return runnable;
    }

    @Nullable
    private R find(String id) {
        try {
            return runnableStore.find(id);
        } catch (StoreException e) {
            //unreadable: act on the transported runnable, the outcome overwrites it
            log.error("Error loading runnable {} {} from store: {}", clazz.getSimpleName(), id, e.getMessage());
            return null;
        }
    }

    private void save(R runnable) {
        try {
            if (runnable.isFinal()) {
                log.debug("delete run {} with state {}", runnable.getId(), runnable.getState());
                runnableStore.remove(runnable.getId());
            } else {
                log.debug("store run {} with state {}", runnable.getId(), runnable.getState());
                runnableStore.store(runnable.getId(), runnable);
            }
        } catch (StoreException e) {
            log.error("Error with store: {}", e.getMessage());
        }
    }

    private void publish(R runnable, @Nullable String previousState) {
        if (eventPublisher != null && runnable != null) {
            RunnableChangedEvent<RunRunnable> event = RunnableChangedEvent.build(runnable, previousState);
            if (log.isTraceEnabled()) {
                log.trace("runnable {} {} event {}", clazz.getSimpleName(), runnable.getId(), event);
            }

            eventPublisher.publishEvent(event);
        }
    }

    /*
     * Retries
     */

    //by HTTP status: server errors and throttling may succeed later, anything else gives the same answer
    protected boolean retryable(K8sFrameworkException e) {
        int status = e.getStatus();
        return status >= 500 || status == 429;
    }

    private boolean expired(RunnableOperationEntry entry) {
        return entry.startedAt().plus(timeout).isBefore(Instant.now());
    }

    private Duration backoff(int attempts) {
        //base delay doubled on every attempt, capped
        long factor = 1L << Math.min(Math.max(attempts - 1, 0), 20);
        Duration delay = baseDelay.multipliedBy(factor);
        return delay.compareTo(maxDelay) > 0 ? maxDelay : delay;
    }

    /**
     * Perform the command again later, as a unit of work observed on its own: a retry continues the observation of
     * the command scheduling it (its trace), a command resumed at startup has none and starts its own
     */
    private void schedule(RunnableOperationEntry entry, Duration delay) {
        Observation parent = observationRegistry.getCurrentObservation();
        scheduler.schedule(
            () ->
                Thread.ofVirtual().start(() -> {
                    try {
                        Observation
                            .createNotStarted("runnable.command", observationRegistry)
                            .contextualName("perform " + entry.operation().getAction())
                            .parentObservation(parent)
                            .lowCardinalityKeyValue("action", String.valueOf(entry.operation().getAction()))
                            .highCardinalityKeyValue("runnable", entry.id())
                            .observe(() -> execute(entry));
                    } catch (RuntimeException e) {
                        log.error("error retrying {} on runnable {}: {}", entry.operation().getAction(), entry.id(), e.getMessage());
                    }
                }),
            delay.toMillis(),
            TimeUnit.MILLISECONDS
        );
    }

    public ResolvableType getResolvableType() {
        return ResolvableType.forClass(clazz);
    }
}
