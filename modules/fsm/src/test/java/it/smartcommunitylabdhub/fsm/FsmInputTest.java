package it.smartcommunitylabdhub.fsm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.smartcommunitylabdhub.fsm.exceptions.InvalidTransitionException;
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
        fsm.perform("GO", 42);
        assertThat(fsm.getCurrentState()).isEqualTo("B");

        Fsm<String, String, Object> other = fsm("A");
        other.perform("GO", 4L);
        assertThat(calls).containsExactly(42, 4);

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
}
