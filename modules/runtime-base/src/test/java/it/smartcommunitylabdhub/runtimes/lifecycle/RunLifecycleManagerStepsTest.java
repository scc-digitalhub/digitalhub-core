/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtimes.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.repositories.EntityRepository;
import it.smartcommunitylabdhub.fsm.exceptions.InvalidTransitionException;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.lifecycle.RunEvent;
import it.smartcommunitylabdhub.runs.specs.RunBaseSpec;
import it.smartcommunitylabdhub.runs.specs.RunBaseStatus;
import it.smartcommunitylabdhub.runtimes.Runtime;
import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs, on the default run fsm: perform moves exactly one step; handle traverses the shortest path
 * (internal use, many steps); handle without traversal (observed states) moves one direct step only.
 */
class RunLifecycleManagerStepsTest {

    private final Map<String, Run> store = new ConcurrentHashMap<>();
    //states written, in order
    private final List<String> writes = new CopyOnWriteArrayList<>();

    private RunLifecycleManager<RunBaseSpec, RunBaseStatus, RunRunnable> manager;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        store.clear();
        writes.clear();

        //runtime callbacks produce nothing: no runnable, no status
        Runtime<RunBaseSpec, RunBaseStatus, RunRunnable> runtime = mock(Runtime.class);

        //in memory repository recording every write
        EntityRepository<Run> repository = mock(EntityRepository.class);
        when(repository.getType()).thenReturn(Run.class);
        when(repository.find(anyString())).thenAnswer(i -> copy(store.get((String) i.getArgument(0))));
        when(repository.get(anyString())).thenAnswer(i -> copy(store.get((String) i.getArgument(0))));
        when(repository.update(anyString(), any(Run.class))).thenAnswer(i -> {
            Run run = copy(i.getArgument(1));
            writes.add(state(run));
            store.put(run.getId(), run);
            return copy(run);
        });

        manager = new RunLifecycleManager<>(runtime);
        manager.setEntityRepository(repository);
        manager.setEventPublisher(e -> {});
        manager.afterPropertiesSet();
    }

    private static Run copy(Run run) {
        if (run == null) {
            return null;
        }

        return Run.builder()
            .id(run.getId())
            .name(run.getName())
            .kind(run.getKind())
            .project(run.getProject())
            .user(run.getUser())
            .spec(new HashMap<>(run.getSpec()))
            .status(new HashMap<>(run.getStatus()))
            .build();
    }

    private static String state(Run run) {
        return (String) run.getStatus().get("state");
    }

    private Run run(String state) {
        Run run = Run.builder()
            .id("r1")
            .name("r1")
            .kind("test+run")
            .project("prj")
            .user("alice")
            .spec(new HashMap<>(Map.of("task", "test+run://prj/t1")))
            .status(new HashMap<String, Serializable>(Map.of("state", state)))
            .build();
        store.put(run.getId(), copy(run));
        return run;
    }

    @Test
    void performMovesOneStep() {
        Run run = run("RUNNING");

        Run res = manager.perform(run, RunEvent.STOP.name());

        assertThat(state(res)).isEqualTo("STOP");
        assertThat(writes).containsExactly("STOP");
    }

    @Test
    void handleWithTraversalMovesMoreThanOneStep() {
        Run run = run("READY");

        Run res = manager.handle(run, "COMPLETED");

        assertThat(state(res)).isEqualTo("COMPLETED");
        assertThat(writes).containsExactly("PENDING", "COMPLETED");
    }

    @Test
    void handleWithoutTraversalMovesOneStep() {
        Run run = run("READY");

        Run res = manager.handle(run, "PENDING", null, false);

        assertThat(state(res)).isEqualTo("PENDING");
        assertThat(writes).containsExactly("PENDING");
    }

    @Test
    void handleWithoutTraversalNeverWalksAPath() {
        Run run = run("READY");

        //reachable only via PENDING: no direct transition, nothing written
        assertThatThrownBy(() -> manager.handle(run, "COMPLETED", null, false)).isInstanceOf(
            InvalidTransitionException.class
        );
        assertThat(writes).isEmpty();
        assertThat(state(store.get("r1"))).isEqualTo("READY");
    }

    @Test
    void handleWithoutTraversalNeverCrossesDeleting() {
        //an observed ERROR on a finished run must not walk -> DELETING -> ERROR
        Run completed = run("COMPLETED");
        assertThatThrownBy(() -> manager.handle(completed, "ERROR", null, false)).isInstanceOf(
            InvalidTransitionException.class
        );

        Run failed = run("ERROR");
        assertThatThrownBy(() -> manager.handle(failed, "ERROR", null, false)).isInstanceOf(
            InvalidTransitionException.class
        );

        assertThat(writes).isEmpty();
    }
}
