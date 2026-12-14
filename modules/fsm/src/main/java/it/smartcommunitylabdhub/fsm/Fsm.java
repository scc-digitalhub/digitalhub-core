/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

/**
 * StateMachine.java
 * <p>
 * This class represents a State Machine that handles the flow of states and transitions based on
 * events and guards. It allows the definition of states and transitions along with their associated
 * actions and guards.
 *
 * @param <S> The type of the states.
 * @param <E> The type of the events.
 * @param <C> The type of the context.
 */

package it.smartcommunitylabdhub.fsm;

import it.smartcommunitylabdhub.fsm.exceptions.InvalidTransitionException;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.Assert;

/*
 * A FSM which manages transitions (w/effects) over states
 * i.e a graph of nodes==states with edges==transitions
 *
 * FSM persists a Context available to all effects.
 * S -> states
 * E -> events for transitions
 * C -> context
 * I -> input for traversal
 */
@Slf4j
public class Fsm<S, E, C> {

    private static final long LOCK_WAIT = 180L; // seconds

    // single lock to ensure atomic actions
    private final ReentrantLock stateLock = new ReentrantLock();

    //current state
    @Getter
    private S currentState;

    //graph as a map state -> definitions of state+transitions
    private Map<S, FsmState<S, E, C>> states;

    //context
    private final C context;

    //last executed transition (ex. to know if it is detached)
    @Getter
    @Nullable
    private Transition<S, E, C> lastTransition;

    public @NotNull C getContext() {
        //NOTE: context shouldn't be modified outside of the FSM
        //TODO enforce immutability via serialization
        return context;
    }

    /**
     * Constructor to create a StateMachine with the initial state and context.
     *
     * @param initialState   The initial state of the StateMachine.
     * @param initialContext The initial context for the StateMachine.
     */
    protected Fsm(@NotNull S initialState, @NotNull C initialContext) {
        Assert.notNull(initialContext, "context must not be null");
        Assert.notNull(initialState, "initial state must not be null");

        this.currentState = initialState;
        this.context = initialContext;
        this.states = new ConcurrentHashMap<>();
    }

    /**
     * Static builder method to create a new StateMachine.
     *
     * @param initialState   The initial state of the StateMachine.
     * @param initialContext The initial context for the StateMachine.
     * @return A new Builder instance to configure and build the StateMachine.
     */
    public static <S, E, C> Builder<S, E, C> builder(S initialState, C initialContext) {
        return new Builder<>(initialState, initialContext);
    }

    public FsmState<S, E, C> getState(S state) {
        return states.get(state);
    }

    /**
     * All the events declared by the transitions of the graph
     */
    public Set<E> getEvents() {
        return states
            .values()
            .stream()
            .filter(s -> s.getTransitions() != null)
            .flatMap(s -> s.getTransitions().stream())
            .map(Transition::getEvent)
            .filter(Objects::nonNull)
            .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Transition the state machine from *current state* to destination, if adjacent
     * Performs transitions between states while walking the path
     *
     * @param targetState The state to transition to.
     * @param input       The input associated with the transition.
     * @param <R>         The type of the input.
     */
    public <I, R> Optional<R> goToState(S targetState, @Nullable I input) throws InvalidTransitionException {
        log.debug("transition to state {}", targetState);

        return acquireLock().flatMap(lockAcquired -> {
            if (Boolean.TRUE.equals(lockAcquired)) {
                log.debug("lock acquired for transition to {}", targetState);

                try {
                    //check if there is an adjacent state for target
                    FsmState<S, E, C> stateDefinition = states.get(currentState);
                    if (stateDefinition == null) {
                        throw new InvalidTransitionException(currentState.toString(), targetState.toString());
                    }

                    Optional<Transition<S, E, C>> transition = stateDefinition.getTransitionForNext(targetState);
                    if (transition.isEmpty()) {
                        // No valid path exists; transition to the error state
                        throw new InvalidTransitionException(currentState.toString(), targetState.toString());
                    }

                    //input must match the declared type, checked before executing
                    checkInput(transition.get(), input);

                    // Execute the transition to next state and collect result.
                    return execute(transition.get(), input);
                } finally {
                    stateLock.unlock();
                }
            }
            return Optional.empty();
        });
    }

    public <I, R> Optional<R> perform(E event, @Nullable I input) throws InvalidTransitionException {
        log.debug("transition for event {}", event);

        return acquireLock().flatMap(lockAcquired -> {
            if (Boolean.TRUE.equals(lockAcquired)) {
                log.debug("lock acquired for transition for event {}", event);
                try {
                    //check if there is a transition for this event connected to current state
                    FsmState<S, E, C> stateDefinition = states.get(currentState);
                    if (stateDefinition == null) {
                        throw new InvalidTransitionException(currentState.toString(), null);
                    }

                    Optional<Transition<S, E, C>> transition = stateDefinition.getTransitionForEvent(event);
                    if (transition.isEmpty()) {
                        // No valid path exists; transition to the error state
                        throw new InvalidTransitionException(currentState.toString(), null);
                    }

                    //input must match the declared type, checked before executing
                    checkInput(transition.get(), input);

                    // Execute the transition to next state and collect result.
                    return execute(transition.get(), input);
                } finally {
                    stateLock.unlock();
                }
            }
            return Optional.empty();
        });
    }

    /**
     * Find the shortest path (at least one step) from the current state to the target state.
     *
     * Breadth-first search over the transition graph, exploring transitions in declaration order:
     * the result is deterministic for a given graph. FSM authors are responsible for avoiding
     * ambiguous paths. When target equals the current state only an explicit cycle (ex. a self
     * loop) is a valid path.
     *
     * @param targetState the state to reach
     * @return the ordered list of states to traverse (the last one is the target), or empty when
     *         no path exists
     */
    public Optional<List<S>> pathTo(@NotNull S targetState) {
        Assert.notNull(targetState, "target state must not be null");

        S start = currentState;
        //parent of each discovered state, used to rebuild the path
        Map<S, S> parents = new HashMap<>();
        Deque<S> queue = new ArrayDeque<>();

        //seed with direct neighbours: the path always has at least one step
        for (S next : nextStates(start)) {
            if (!parents.containsKey(next)) {
                parents.put(next, start);
                queue.add(next);
            }
        }

        while (!queue.isEmpty()) {
            S state = queue.poll();
            if (state.equals(targetState)) {
                //rebuild path backwards until the start
                LinkedList<S> path = new LinkedList<>();
                S cur = state;
                do {
                    path.addFirst(cur);
                    cur = parents.get(cur);
                } while (cur != null && !cur.equals(start));

                return Optional.of(List.copyOf(path));
            }

            for (S next : nextStates(state)) {
                if (!parents.containsKey(next)) {
                    parents.put(next, state);
                    queue.add(next);
                }
            }
        }

        return Optional.empty();
    }

    /**
     * Check if the input is accepted by every transition along the given path, starting from the
     * current state. To be used on a planned path BEFORE starting: a step rejecting the input would
     * leave the previous ones done.
     *
     * @param path  the ordered list of states to traverse (as from {@link #pathTo})
     * @param input the input given to every step
     * @return true when every transition accepts the input (and the path is valid)
     */
    public boolean accepts(@NotNull List<S> path, @Nullable Object input) {
        Assert.notNull(path, "path must not be null");

        S from = currentState;
        for (S next : path) {
            FsmState<S, E, C> definition = states.get(from);
            if (definition == null) {
                return false;
            }

            Optional<Transition<S, E, C>> transition = definition.getTransitionForNext(next);
            if (transition.isEmpty() || !transition.get().accepts(input)) {
                return false;
            }

            from = next;
        }

        return true;
    }

    /**
     * Check if the input is accepted by the direct transition from the current state to the target
     *
     * @return true when the direct transition exists and accepts the input
     */
    public boolean accepts(@NotNull S targetState, @Nullable Object input) {
        return accepts(List.of(targetState), input);
    }

    private void checkInput(Transition<S, E, C> transition, @Nullable Object input) {
        if (!transition.accepts(input)) {
            String from = String.valueOf(currentState);
            String to = String.valueOf(transition.getNextState());
            String expected = transition.getInputType() != null ? transition.getInputType().getSimpleName() : "any";
            throw new InvalidTransitionException(
                from,
                to,
                "Invalid input for transition from state " +
                from +
                " to state " +
                to +
                ": expected " +
                expected +
                ", got " +
                input.getClass().getSimpleName()
            );
        }
    }

        private List<S> nextStates(S state) {
        FsmState<S, E, C> definition = states.get(state);
        if (definition == null || definition.getTransitions() == null) {
            return List.of();
        }

        return definition.getTransitions().stream().map(Transition::getNextState).toList();
    }

    private <I, R> Optional<R> execute(@NotNull Transition<S, E, C> transition, @Nullable I input) {
        S nextState = transition.getNextState();
        E event = transition.getEvent();

        log.trace("execute transition from {} for event {} towards {}", currentState, event, nextState);

        //apply logic (note explicit type cast!)
        Optional<TransitionLogic<S, E, C, I, R>> fn = transition.getInternalLogic();
        Optional<R> result = fn.flatMap(callback -> callback.apply(currentState, nextState, event, context, input));

        // Update the current state
        currentState = nextState;
        lastTransition = transition;

        return result;
    }

    /**
     * Attempt to acquire a lock with a timeout.
     *
     * @return An {@code Optional<Boolean>} representing the lock acquisition result. If the lock is
     * acquired successfully, it contains {@code true}; otherwise, it contains
     * {@code false}.
     */
    private Optional<Boolean> acquireLock() {
        try {
            boolean lockAcquired = stateLock.tryLock(LOCK_WAIT, TimeUnit.SECONDS);
            return Optional.of(lockAcquired); // Return Optional with lock acquisition result.
        } catch (InterruptedException e) {
            log.error(e.getMessage());
            return Optional.empty(); // Return Optional.empty() in case of an interruption or
            // exception.
        }
    }

    //factory: the definition of the graph, creating fsm instances bound to a state and a context
    public static interface Factory<S, E, C> {
        Fsm<S, E, C> create(S initialState, C context);

        /**
         * The states defined by the factory, with their transitions: the definition of the graph,
         * without a current state nor a context. Read only.
         */
        Collection<FsmState<S, E, C>> getStates();
    }

    // Builder
    public static class Builder<S, E, C> {

        private final S currentState;

        @Getter
        private final Map<S, FsmState<S, E, C>> states;

        private final C initialContext;

        public Builder(S initialState, C initialContext) {
            this.currentState = initialState;
            this.initialContext = initialContext;
            this.states = new ConcurrentHashMap<>();
        }

        /**
         * Adds a state and its definition to the builder's configuration.
         *
         * @param state The state to add.
         * @return This builder instance of the state, allowing for method chaining.
         */

        public Builder<S, E, C> withState(S state, FsmState<S, E, C> stateDefinition) {
            states.put(state, stateDefinition);
            return this;
        }

        public Fsm<S, E, C> build() {
            Fsm<S, E, C> stateMachine = new Fsm<>(currentState, initialContext);
            stateMachine.states = Collections.unmodifiableMap(states);

            return stateMachine;
        }
    }
}
