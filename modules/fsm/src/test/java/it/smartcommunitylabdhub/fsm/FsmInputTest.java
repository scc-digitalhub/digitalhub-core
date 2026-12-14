package it.smartcommunitylabdhub.fsm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.smartcommunitylabdhub.fsm.exceptions.InvalidTransitionException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class FsmInputTest {

    /*
     * A -(GO)-> B : accepts Number
     * B -> C      : accepts any input
     * C -> D      : accepts String
     */
    private final List<Object> calls = new CopyOnWriteArrayList<>();

    private Fsm<String, String, Object> fsm(String initial) {
        return new Fsm.Builder<String, String, Object>(initial, new Object())
            .withState(
                "A",
                new FsmState<>(
                    "A",
                    List.of(
                        new Transition.Builder<String, String, Object>()
                            .event("GO")
                            .nextState("B")
                            .withInternalLogic(Number.class, (cur, next, ev, ctx, in) -> {
                                calls.add(in.intValue());
                                return Optional.empty();
                            })
                            .build()
                    )
                )
            )
            .withState(
                "B",
                new FsmState<>(
                    "B",
                    List.of(
                        new Transition.Builder<String, String, Object>()
                            .nextState("C")
                            .withInternalLogic((cur, next, ev, ctx, in) -> {
                                calls.add(String.valueOf(in));
                                return Optional.empty();
                            })
                            .build()
                    )
                )
            )
            .withState(
                "C",
                new FsmState<>(
                    "C",
                    List.of(new Transition.Builder<String, String, Object>().nextState("D").input(String.class).build())
                )
            )
            .withState("D", new FsmState<>("D", List.of()))
            .build();
    }

    @Test
    void performRejectsAMismatchedInputBeforeExecuting() {
        Fsm<String, String, Object> fsm = fsm("A");

        assertThatThrownBy(() -> fsm.perform("GO", "not-a-number")).isInstanceOf(InvalidTransitionException.class);

        //nothing executed: the typed logic would have failed casting the input
        assertThat(calls).isEmpty();
        assertThat(fsm.getCurrentState()).isEqualTo("A");
    }

    @Test
    void matchingSubtypeOrNullInputIsAccepted() {
        Fsm<String, String, Object> fsm = fsm("A");
        fsm.perform("GO", 1);
        assertThat(fsm.getCurrentState()).isEqualTo("B");

        Fsm<String, String, Object> other = fsm("A");
        other.perform("GO", 2L);
        assertThat(calls).containsExactly(1, 2);

        //undeclared type: anything goes, null always accepted
        fsm.goToState("C", "anything");
        fsm.goToState("D", null);
        assertThat(fsm.getCurrentState()).isEqualTo("D");
    }

    @Test
    void goToStateRejectsAMismatchedInputBeforeExecuting() {
        Fsm<String, String, Object> fsm = fsm("C");

        assertThatThrownBy(() -> fsm.goToState("D", 1)).isInstanceOf(InvalidTransitionException.class);
        assertThat(fsm.getCurrentState()).isEqualTo("C");
    }

    @Test
    void acceptsChecksEveryStepOfThePath() {
        Fsm<String, String, Object> fsm = fsm("A");
        List<String> path = fsm.pathTo("D").orElseThrow();
        assertThat(path).containsExactly("B", "C", "D");

        //A->B wants a number, C->D wants a string: no input fits both
        assertThat(fsm.accepts(path, 1)).isFalse();
        assertThat(fsm.accepts(path, "x")).isFalse();
        assertThat(fsm.accepts(path, null)).isTrue();

        //partial paths
        assertThat(fsm.accepts(List.of("B", "C"), 1)).isTrue();
        assertThat(fsm.accepts("B", "x")).isFalse();

        //invalid path
        assertThat(fsm.accepts(List.of("C"), null)).isFalse();

        //checking never moves the fsm
        assertThat(fsm.getCurrentState()).isEqualTo("A");
        assertThat(calls).isEmpty();
    }

    /*
     * Actionable transitions and the definition of the graph
     */

    @Test
    void onlyTransitionsWithAnEventCanBeActionable() {
        Transition.Builder<String, String, Object> builder = new Transition.Builder<String, String, Object>()
            .nextState("B")
            .actionable();

        assertThatThrownBy(builder::build).isInstanceOf(IllegalArgumentException.class);

        Transition<String, String, Object> tx = new Transition.Builder<String, String, Object>()
            .event("GO")
            .nextState("B")
            .actionable()
            .build();
        assertThat(tx.isActionable()).isTrue();
        assertThat(new Transition.Builder<String, String, Object>().event("GO").nextState("B").build().isActionable())
            .isFalse();
    }

    @Test
    void factoryExposesTheDefinedStatesMergedAndReadOnly() {
        Transition<String, String, Object> go = new Transition.Builder<String, String, Object>()
            .event("GO")
            .nextState("B")
            .actionable()
            .build();
        Transition<String, String, Object> next = new Transition.Builder<String, String, Object>().nextState("C").build();

        //two builders defining the same state: transitions are merged, as when creating an fsm
        AbstractFsmFactory<String, String, Object> factory = new AbstractFsmFactory<>(
            List.of(
                () -> new FsmState<>("A", List.of(go)),
                () -> new FsmState<>("A", List.of(next)),
                () -> new FsmState<>("B", List.of())
            )
        ) {};

        Collection<FsmState<String, String, Object>> states = factory.getStates();
        assertThat(states).extracting(FsmState::getState).containsExactlyInAnyOrder("A", "B");

        FsmState<String, String, Object> a = states.stream().filter(s -> "A".equals(s.getState())).findFirst().get();
        assertThat(a.getTransitions()).containsExactlyInAnyOrder(go, next);
        assertThat(a.getTransitionForEvent("GO").orElseThrow().isActionable()).isTrue();

        //read only: neither the states nor their transitions can be changed
        assertThatThrownBy(() -> states.clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> a.getTransitions().clear()).isInstanceOf(UnsupportedOperationException.class);

        //the same graph the fsm instances are created with
        assertThat(factory.create("A", new Object()).getState("A").getTransitions()).containsExactlyInAnyOrder(go, next);
    }
}
