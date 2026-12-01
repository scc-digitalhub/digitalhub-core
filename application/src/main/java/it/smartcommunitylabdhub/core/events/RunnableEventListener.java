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

package it.smartcommunitylabdhub.core.events;

import it.smartcommunitylabdhub.authorization.UserAuthenticationManager;
import it.smartcommunitylabdhub.authorization.UserAuthenticationManagerBuilder;
import it.smartcommunitylabdhub.authorization.providers.NoOpAuthenticationProvider;
import it.smartcommunitylabdhub.commons.accessors.fields.StatusFieldAccessor;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.core.runs.lifecycle.KindAwareRunLifecycleManager;
import it.smartcommunitylabdhub.fsm.exceptions.InvalidTransitionException;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.RunManager;
import it.smartcommunitylabdhub.runs.lifecycle.RunState;
import it.smartcommunitylabdhub.runtimes.events.RunnableChangedEvent;
import it.smartcommunitylabdhub.runtimes.store.RunnableStore;
import java.util.Collection;
import java.util.Collections;
import java.util.concurrent.ScheduledFuture;
import java.util.function.BiConsumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.Message;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.TransientSecurityContext;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

@Component
@Slf4j
public class RunnableEventListener {

    private static final int WORK_TIMEOUT = 60;

    private final RunManager runService;
    private final KindAwareRunLifecycleManager runManager;
    private Collection<RunnableStore<?>> stores = Collections.emptyList();
    private UserAuthenticationManager authenticationManager;
    private ThreadPoolTaskScheduler taskScheduler;

    public RunnableEventListener(RunManager runService, KindAwareRunLifecycleManager runManager) {
        Assert.notNull(runManager, "run manager is required");
        Assert.notNull(runService, "run service is required");
        this.runService = runService;
        this.runManager = runManager;
    }

    @Autowired(required = false)
    public void setStores(Collection<RunnableStore<?>> stores) {
        this.stores = stores;
    }

    @Autowired
    public void setAuthenticationManagerBuilder(UserAuthenticationManagerBuilder authenticationManagerBuilder) {
        this.authenticationManager = authenticationManagerBuilder.build(new NoOpAuthenticationProvider());
    }

    @Autowired
    @Qualifier("taskScheduler")
    public void setTaskScheduler(ThreadPoolTaskScheduler taskScheduler) {
        this.taskScheduler = taskScheduler;
    }

    /*
     * Set security context on the current thread, run the lambda, then clear.
     * The caller (rex- thread) blocks for the duration, preserving backpressure
     * from the bounded runnableQueueChannel.
     */
    private void wrap(Run run, RunRunnable runnable, BiConsumer<Run, RunRunnable> lambda) {
        String user = runnable.getUser();

        log.trace("wrap run callback for user {}", String.valueOf(user));
        if (user != null) {
            // TODO restore user roles/context?
            UsernamePasswordAuthenticationToken userAuth = new UsernamePasswordAuthenticationToken(
                user,
                null,
                Collections.singleton(new SimpleGrantedAuthority("ROLE_USER"))
            );
            // restore user roles/context
            Authentication auth = userAuth;
            if (authenticationManager != null) {
                //process to get full credentials
                auth = authenticationManager.process(userAuth);
            }
            SecurityContext ctx = new TransientSecurityContext(auth);
            SecurityContextHolder.setContext(ctx);
        }
        try {
            lambda.accept(run, runnable);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    public void handle(Message<RunnableChangedEvent<RunRunnable>> message) {
        if (log.isTraceEnabled()) {
            log.trace("received message: {}", message);
        }

        RunnableChangedEvent<RunRunnable> event = message.getPayload();
        receive(event);

        if (log.isTraceEnabled()) {
            log.trace("finished handling message: {}", message);
        }
    }

    // @Async
    // @EventListener
    public void receive(RunnableChangedEvent<RunRunnable> event) {
        if (event.getState() == null) {
            return;
        }

        log.debug("onChanged run with id {}: {}", event.getId(), event.getState());
        if (log.isTraceEnabled()) {
            log.trace("event: {}", event);
        }

        String id = event.getId();

        Thread self = Thread.currentThread();
        ScheduledFuture<?> watchdog = taskScheduler.schedule(
            () -> {
                log.warn(
                    "Work timeout ({}s) exceeded for run {}, interrupting thread {}",
                    WORK_TIMEOUT,
                    id,
                    self.getName()
                );
                self.interrupt();
            },
            java.time.Instant.now().plusSeconds(WORK_TIMEOUT)
        );

        try {
            // read event
            String state = event.getState();

            // Use service to retrieve the run and check if state is changed
            Run run = runService.find(id);
            if (run == null) {
                log.warn("Run with id {} not found", id);
                // orphan run, remove from store
                if (stores != null) {
                    stores.forEach(store -> {
                        try {
                            RunRunnable rr = store.find(id);
                            if (rr != null) {
                                log.warn(
                                    "Remove orphaned runnable {} from store {}",
                                    id,
                                    store.getResolvableType().resolve().getName()
                                );
                                store.remove(id);
                            }
                        } catch (StoreException e) {
                            // ignore
                        }
                    });
                }
                return;
            }

            if (state == null) {
                log.error("State is null for run id {}", id);
                return;
            }

            //runnables never drive a run delete: DELETING/DELETED only acknowledge a delete requested by
            //the core (the run delete, or the cleanup of completed or failed runs)
            if (RunState.DELETING.name().equals(state) || RunState.DELETED.name().equals(state)) {
                log.debug("runnable for run {} {}, nothing to handle", id, state);
                return;
            }

            //a run being deleted only reacts to a failed delete
            String runState = StatusFieldAccessor.with(run.getStatus()).getState();
            if (RunState.DELETING.name().equals(runState)) {
                if (RunState.ERROR.name().equals(state)) {
                    wrap(run, event.getRunnable(), (r, rb) -> runManager.handle(r, RunState.ERROR.name(), rb, false));
                } else {
                    log.debug("run {} is deleting, ignore runnable state {}", id, state);
                }
                return;
            }

            // handle with manager
            // Note: we always handle the event, as it can be a progress update
            // even if the state is the same (e.g., RUNNING)
            // Moreover, some runtimes may not update the state properly
            // and we want to be sure to handle the event
            // Thus, we rely on the manager to handle idempotency and state checks
            // before applying any change
            // This also allows to handle events like STOPPED or DELETED
            // even if the state is not changed
            // Finally, we may want to log or track progress even if the state is the same
            // for monitoring purposes
            //observed state: one direct step, never a path (paths may cross commands as STOP, RESUME, DELETE)
            wrap(run, event.getRunnable(), (r, rb) -> runManager.handle(r, state, rb, false));
        } catch (InvalidTransitionException e) {
            //no direct transition from the current state: stale or repeated observation, ignore
            log.debug("ignore runnable state {} for run {}: {}", event.getState(), id, e.getMessage());
        } catch (Exception e) {
            log.error("Error handling runnable changed event: {}", e.getMessage(), e);
        } finally {
            watchdog.cancel(false);
            // clear interrupt flag set by watchdog if it fired just before/during cancel
            if (Thread.interrupted()) {
                log.warn(
                    "Watchdog interrupt was delivered for run {}, handler may have been cut short on thread {}",
                    id,
                    Thread.currentThread().getName()
                );
            }
        }
    }
}
