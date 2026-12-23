/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

/**
 * Copyright 2025 the original author or authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package it.smartcommunitylabdhub.runtimes.lifecycle;

import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.utils.UserAuthenticationHelper;
import it.smartcommunitylabdhub.commons.audit.AuditPublisher;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.infrastructure.Credentials;
import it.smartcommunitylabdhub.commons.infrastructure.SecuredRunnable;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;
import it.smartcommunitylabdhub.core.lifecycle.BaseLifecycleManager;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.lifecycle.RunEvent;
import it.smartcommunitylabdhub.runs.lifecycle.RunState;
import it.smartcommunitylabdhub.runs.specs.RunBaseSpec;
import it.smartcommunitylabdhub.runs.specs.RunBaseStatus;
import it.smartcommunitylabdhub.runtimes.Runtime;
import it.smartcommunitylabdhub.runtimes.events.RunnableMessagePublisher;
import it.smartcommunitylabdhub.runtimes.store.RunnableStore;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.function.BiConsumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;

@Slf4j
public class RunLifecycleManager<
    S extends RunBaseSpec,
    Z extends RunBaseStatus,
    R extends RunRunnable
> extends BaseLifecycleManager<Run> {

    protected RunnableMessagePublisher runnablePublisher;

    //runnable stores across frameworks: the runnable of a run has the run id
    protected Collection<RunnableStore<?>> runnableStores = Collections.emptyList();

    public RunLifecycleManager(Runtime<S, Z, R> runtime) {
        this(new RunFsmFactory<>(runtime));
    }

    public RunLifecycleManager(RunFsmFactory<S, Z, R> fsmFactory) {
        //fix internal types because we have a different signature
        //this will shadow superclass generic visibility
        super(Run.class);
        //set fsm factory
        this.setFsmFactory(fsmFactory);
    }

    //audit of the credentials handed to the workload
    public static final String AUDIT_CREDENTIALS_ISSUE = "credentials.issue";

    protected AuditPublisher auditPublisher;

    @Autowired(required = false)
    public void setAuditPublisher(AuditPublisher auditPublisher) {
        this.auditPublisher = auditPublisher;
    }

    @Autowired(required = false)
    public void setRunnablePublisher(RunnableMessagePublisher runnablePublisher) {
        this.runnablePublisher = runnablePublisher;
    }

    @Autowired(required = false)
    public void setRunnableStores(Collection<RunnableStore<?>> runnableStores) {
        if (runnableStores != null) {
            this.runnableStores = runnableStores;
        }
    }

    @Override
    public <I extends Serializable, RT extends Serializable> Run handle(
        @NotNull Run dto,
        String nextStateValue,
        I input,
        BiConsumer<Run, RT> effect,
        boolean traverse
    ) {
        //by default we expect a runnable operation as optional output from runtimes
        BiConsumer<Run, RT> callback = (run, output) -> {
            if (output instanceof RunnableOperation<?> operation) {
                dispatch(run, operation);
            }

            //if provided, execute the effect
            if (effect != null) {
                effect.accept(run, output);
            }
        };

        return super.handle(dto, nextStateValue, input, callback, traverse);
    }

    @Override
    public <I extends Serializable, RT extends Serializable> Run perform(
        @NotNull Run dto,
        @NotNull String event,
        I input,
        BiConsumer<Run, RT> effect
    ) {
        //by default we expect a runnable operation as optional output from runtimes
        BiConsumer<Run, RT> callback = (run, output) -> {
            if (output instanceof RunnableOperation<?> operation) {
                dispatch(run, operation);
            }

            if (RunEvent.DELETE.name().equals(event) && RunState.DELETING.name().equals(state(run))) {
                //after the detached effects, within the turn: the runnable is a child of the run
                if (hasRunnable(run.getId())) {
                    //still there: run the detached delete again, later
                    log.debug("runnable for run {} still present, delete again", run.getId());
                    perform(run, RunEvent.DELETE.name());
                } else {
                    log.debug("runnable for run {} gone, complete delete", run.getId());
                    handle(run, RunState.DELETED.name());
                }
            }

            //if provided, execute the effect
            if (effect != null) {
                effect.accept(run, output);
            }
        };

        return super.perform(dto, event, input, callback);
    }

    /**
     * Check the runnable stores for the runnable of the run: unknown means present
     */
    protected boolean hasRunnable(String id) {
        for (RunnableStore<?> store : runnableStores) {
            try {
                if (store.find(id) != null) {
                    return true;
                }
            } catch (StoreException e) {
                log.error("error reading runnable {} from store: {}", id, e.getMessage());
                return true;
            }
        }

        return false;
    }

    /**
     * Post processors work on the runnable, never on the envelope: unwrap, process, rewrap
     */
    @Override
    @SuppressWarnings("unchecked")
    protected <O extends Serializable> O postProcessOutput(@NotNull Run dto, @NotNull String state, O output) {
        if (output instanceof RunnableOperation<?> operation && operation.getRunnable() != null) {
            RunRunnable runnable = super.postProcessOutput(dto, state, operation.getRunnable());
            return (O) RunnableOperation.of(operation.getAction(), runnable);
        }

        return super.postProcessOutput(dto, state, output);
    }

    private void dispatch(Run run, RunnableOperation<?> operation) {
        RunRunnable runnable = operation.getRunnable();
        if (runnable == null) {
            return;
        }

        //runnables always act on behalf of the run OWNER: async callbacks restore this identity
        if (run != null && run.getUser() != null) {
            runnable.setUser(run.getUser());
        }

        //credentials leave core with the runnable: recorded for the user they belong to (the owner context)
        if (runnable instanceof SecuredRunnable secured) {
            auditCredentials(secured.getCredentials());
        }

        //publish to dispatcher, we will receive a callback
        if (runnablePublisher != null) {
            if (log.isTraceEnabled()) {
                log.trace("publishing operation {} as message to dispatcher", operation);
            }
            runnablePublisher.publish(operation);
        } else {
            if (log.isTraceEnabled()) {
                log.trace("publishing operation {} as event to listener", operation);
            }
            this.eventPublisher.publishEvent(operation);
        }
    }

    private void auditCredentials(Collection<Credentials> credentials) {
        if (credentials == null || credentials.isEmpty()) {
            return;
        }

        UserAuthentication user = UserAuthenticationHelper.getUserAuthentication();
        ArrayList<String> types = new ArrayList<>(
            credentials.stream().filter(c -> c != null).map(c -> c.getClass().getSimpleName()).toList()
        );
        LinkedHashMap<String, Serializable> payload = new LinkedHashMap<>();
        payload.put("credentials", types);
        UserAuthenticationHelper.publish(
            user,
            AUDIT_CREDENTIALS_ISSUE,
            "ok",
            payload,
            auditPublisher != null ? auditPublisher::publish : null
        );
    }
}
