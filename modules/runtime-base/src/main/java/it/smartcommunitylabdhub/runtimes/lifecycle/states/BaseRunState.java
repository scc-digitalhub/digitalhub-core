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

package it.smartcommunitylabdhub.runtimes.lifecycle.states;

import it.smartcommunitylabdhub.commons.accessors.spec.RunSpecAccessor;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableAction;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;
import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.fsm.FsmState;
import it.smartcommunitylabdhub.fsm.Transition;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.lifecycle.RunEvent;
import it.smartcommunitylabdhub.runs.lifecycle.RunState;
import it.smartcommunitylabdhub.runs.specs.RunBaseSpec;
import it.smartcommunitylabdhub.runs.specs.RunBaseStatus;
import it.smartcommunitylabdhub.runtimes.Runtime;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ResolvableType;
import org.springframework.util.Assert;

@Slf4j
public class BaseRunState<
    X extends RunBaseSpec,
    Z extends RunBaseStatus,
    R extends RunRunnable
> implements FsmState.Builder<String, String, Run> {

    protected final String state;
    protected final Runtime<X, Z, R> runtime;

    //runnable type accepted as input by the transitions: R as bound by the runtime class
    protected final Class<R> runnableType;

    protected List<Transition<String, String, Run>> txs;

    public BaseRunState(String state, Runtime<X, Z, R> runtime) {
        Assert.notNull(state, "state is required");
        Assert.notNull(runtime, "runtime is required");

        this.state = state;
        this.runtime = runtime;
        this.runnableType = resolveRunnableType(runtime);
    }

    /**
     * Resolve R from the generics of the runtime class (subclass trick), falling back to the bound
     */
    @SuppressWarnings("unchecked")
    protected static <R extends RunRunnable> Class<R> resolveRunnableType(Runtime<?, ?, R> runtime) {
        Class<?> type = ResolvableType.forClass(runtime.getClass())
            .as(Runtime.class)
            .getGeneric(2)
            .resolve(RunRunnable.class);
        return (Class<R>) type;
    }

    public FsmState<String, String, Run> build() {
        return new FsmState<>(state, txs);
    }

    /**
     * The command for the runnable built by the runtime: the operation is part of the transition output
     */
    protected Optional<RunnableOperation<R>> operation(RunnableAction action, R runnable) {
        return runnable != null ? Optional.of(RunnableOperation.of(action, runnable)) : Optional.empty();
    }

    //TODO evaluate splitting to factory classes
    protected Transition.Builder<String, String, Run> toError() {
        //(ERROR)->ERROR: observed (handle, with the runnable) or commanded (perform ERROR)
        return errorTransition().event(RunEvent.ERROR.name());
    }

    protected Transition.Builder<String, String, Run> toErrorObserved() {
        //->ERROR reachable only via handle: no command can interrupt (ex. a detached delete)
        return errorTransition();
    }

    private Transition.Builder<String, String, Run> errorTransition() {
        return new Transition.Builder<String, String, Run>()
            .nextState(RunState.ERROR.name())
            .input(runnableType)
            .<R, RunnableOperation<R>>withInternalLogic((currentState, nextState, event, run, runnable) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //runtime callback
                Optional.ofNullable(runtime.onError(run, runnable)).ifPresent(status ->
                    run.setStatus(MapUtils.mergeMultipleMaps(run.getStatus(), status.toMap()))
                );

                //final state, cleanup: observed, handled or commanded alike (nothing left behind), the
                //runtime decides if there is anything to delete (404 is done). A failed delete is not
                //cleaned up again
                if (!RunState.DELETING.name().equals(currentState)) {
                    return operation(RunnableAction.DELETE, runtime.delete(run));
                }

                return Optional.empty();
            });
    }

    protected Transition.Builder<String, String, Run> toDeleting() {
        //(DELETE)->DELETING, detached: effects (finalizers) then the conclusion by the lifecycle manager
        //the runtime delete is requested on every pass (idempotent, retry)
        return new Transition.Builder<String, String, Run>()
            .event(RunEvent.DELETE.name())
            .nextState(RunState.DELETING.name())
            .detached()
            .input(runnableType)
            .<R, RunnableOperation<R>>withInternalLogic((currentState, nextState, event, run, runnable) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //delete via runtime
                return operation(RunnableAction.DELETE, runtime.delete(run));
            });
    }

    protected Transition.Builder<String, String, Run> toDelete() {
        //(DELETE)->DELETED
        //NOTE: this is a final state transition, no event triggers it
        return new Transition.Builder<String, String, Run>()
            // .event(RunEvent.DELETE.name())
            .nextState(RunState.DELETED.name())
            .input(runnableType)
            .<R, R>withInternalLogic((currentState, nextState, event, run, runnable) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //runtime callback
                Optional.ofNullable(runtime.onDeleted(run, runnable)).ifPresent(status ->
                    run.setStatus(MapUtils.mergeMultipleMaps(run.getStatus(), status.toMap()))
                );

                return Optional.empty();
            });
    }

    protected Transition.Builder<String, String, Run> toReady() {
        //(RUN)->READY
        return new Transition.Builder<String, String, Run>()
            .event(RunEvent.RUN.name())
            .actionable()
            .nextState(RunState.READY.name())
            .input(runnableType)
            .<R, RunnableOperation<R>>withInternalLogic((currentState, nextState, event, run, i) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //run via runtime
                R runnable = runtime.run(run);
                if (runnable != null) {
                    //runtime callback
                    Optional.ofNullable(runtime.onReady(run, runnable)).ifPresent(status ->
                        run.setStatus(MapUtils.mergeMultipleMaps(run.getStatus(), status.toMap()))
                    );
                }
                return operation(RunnableAction.RUN, runnable);
            });
    }

    protected Transition.Builder<String, String, Run> toPending() {
        //(EXECUTE)->RUNNING
        // NOTE: this is a callback, no event triggers it
        return new Transition.Builder<String, String, Run>()
            // .event(RunEvent.SCHEDULE.name())
            .nextState(RunState.PENDING.name())
            .input(runnableType)
            .<R, R>withInternalLogic((currentState, nextState, event, run, runnable) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //runtime callback
                //TODO

                return Optional.empty();
            });
    }

    protected Transition.Builder<String, String, Run> toRunning() {
        //(EXECUTE)->RUNNING
        // NOTE: this is a callback, no event triggers it
        return new Transition.Builder<String, String, Run>()
            // .event(RunEvent.EXECUTE.name())
            .nextState(RunState.RUNNING.name())
            .input(runnableType)
            .<R, R>withInternalLogic((currentState, nextState, event, run, runnable) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //runtime callback
                Optional.ofNullable(runtime.onRunning(run, runnable)).ifPresent(status ->
                    run.setStatus(MapUtils.mergeMultipleMaps(run.getStatus(), status.toMap()))
                );

                return Optional.empty();
            });
    }

    protected Transition.Builder<String, String, Run> loopRunning() {
        //(LOOP)->RUNNING
        // NOTE: this is a callback, no event trigger
        return new Transition.Builder<String, String, Run>()
            // .event(RunEvent.LOOP.name())
            .nextState(RunState.RUNNING.name())
            .input(runnableType)
            .<R, R>withInternalLogic((currentState, nextState, event, run, runnable) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //runtime callback
                Optional.ofNullable(runtime.onRunning(run, runnable)).ifPresent(status ->
                    run.setStatus(MapUtils.mergeMultipleMaps(run.getStatus(), status.toMap()))
                );

                return Optional.empty();
            });
    }

    protected Transition.Builder<String, String, Run> toCompleted() {
        //(COMPLETE)->COMPLETED
        //NOTE: this is a final state, no event should trigger it
        return new Transition.Builder<String, String, Run>()
            // .event(RunEvent.COMPLETE.name())
            .nextState(RunState.COMPLETED.name())
            .input(runnableType)
            .<R, RunnableOperation<R>>withInternalLogic((currentState, nextState, event, run, runnable) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //runtime callback
                Optional.ofNullable(runtime.onComplete(run, runnable)).ifPresent(status ->
                    run.setStatus(MapUtils.mergeMultipleMaps(run.getStatus(), status.toMap()))
                );

                //final state, cleanup (a failed delete is not cleaned up again)
                if (runnable != null && !RunState.DELETING.name().equals(currentState)) {
                    return operation(RunnableAction.DELETE, runtime.delete(run));
                }

                return Optional.empty();
            });
    }

    protected Transition.Builder<String, String, Run> toStop() {
        //(STOP)->STOP
        return new Transition.Builder<String, String, Run>()
            .event(RunEvent.STOP.name())
            .actionable()
            .nextState(RunState.STOP.name())
            .input(runnableType)
            .<R, RunnableOperation<R>>withInternalLogic((currentState, nextState, event, run, runnable) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //stop via runtime
                return operation(RunnableAction.STOP, runtime.stop(run));
            });
    }

    protected Transition.Builder<String, String, Run> toStopped() {
        //(STOP)->STOPPED
        //NOTE: this is a callback, no event should trigger it
        return new Transition.Builder<String, String, Run>()
            // .event(RunEvent.STOP.name())
            .nextState(RunState.STOPPED.name())
            .input(runnableType)
            .<R, R>withInternalLogic((currentState, nextState, event, run, runnable) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //runtime callback
                Optional.ofNullable(runtime.onStopped(run, runnable)).ifPresent(status ->
                    run.setStatus(MapUtils.mergeMultipleMaps(run.getStatus(), status.toMap()))
                );

                return Optional.empty();
            });
    }

    protected Transition.Builder<String, String, Run> toResume() {
        //(RESUME)->RESUME
        return new Transition.Builder<String, String, Run>()
            .event(RunEvent.RESUME.name())
            .actionable()
            .nextState(RunState.RESUME.name())
            .input(runnableType)
            .<R, RunnableOperation<R>>withInternalLogic((currentState, nextState, event, run, runnable) -> {
                RunSpecAccessor specAccessor = RunSpecAccessor.with(run.getSpec());
                if (specAccessor.isLocalExecution()) {
                    return Optional.empty();
                }

                //resume via runtime
                return operation(RunnableAction.RESUME, runtime.resume(run));
            });
    }
}
