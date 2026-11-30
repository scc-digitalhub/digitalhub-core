/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtimes.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import it.smartcommunitylabdhub.commons.infrastructure.PostProcessor;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableAction;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;
import it.smartcommunitylabdhub.commons.repositories.EntityRepository;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.lifecycle.RunEvent;
import it.smartcommunitylabdhub.runs.specs.RunBaseSpec;
import it.smartcommunitylabdhub.runs.specs.RunBaseStatus;
import it.smartcommunitylabdhub.runtimes.Runtime;
import it.smartcommunitylabdhub.runtimes.events.RunnableMessagePublisher;
import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.Getter;
import lombok.Setter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;

/**
 * Runs dispatch commands as envelopes, on the channel or as application events; post processors see the
 * runnable, never the envelope.
 */
class RunLifecycleManagerDispatchTest {

    private final Map<String, Run> store = new ConcurrentHashMap<>();
    private final List<Object> events = new CopyOnWriteArrayList<>();
    private final List<Object> messages = new CopyOnWriteArrayList<>();
    private final List<Object> postProcessed = new CopyOnWriteArrayList<>();

    private Runtime<RunBaseSpec, RunBaseStatus, RunRunnable> runtime;
    private RunLifecycleManager<RunBaseSpec, RunBaseStatus, RunRunnable> manager;

    @Getter
    @Setter
    static class TestRunnable implements RunRunnable {

        private String id;
        private String user;
        private String state;
        private String message;
        private String error;

        TestRunnable(String id) {
            this.id = id;
        }

        public String getFramework() {
            return "test";
        }

        public String getTask() {
            return "test";
        }

        public String getProject() {
            return "prj";
        }
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        store.clear();
        events.clear();
        messages.clear();
        postProcessed.clear();

        runtime = mock(Runtime.class);
        when(runtime.stop(any(Run.class))).thenAnswer(i -> new TestRunnable(((Run) i.getArgument(0)).getId()));
        when(runtime.run(any(Run.class))).thenAnswer(i -> new TestRunnable(((Run) i.getArgument(0)).getId()));

        EntityRepository<Run> repository = mock(EntityRepository.class);
        when(repository.getType()).thenReturn(Run.class);
        when(repository.find(anyString())).thenAnswer(i -> copy(store.get((String) i.getArgument(0))));
        when(repository.get(anyString())).thenAnswer(i -> copy(store.get((String) i.getArgument(0))));
        when(repository.update(anyString(), any(Run.class))).thenAnswer(i -> {
            Run run = copy(i.getArgument(1));
            store.put(run.getId(), run);
            return copy(run);
        });

        manager = new RunLifecycleManager<>(runtime);
        manager.setEntityRepository(repository);
        manager.setEventPublisher(events::add);
        //post processors record what they receive
        PostProcessor<Run> recorder = (stage, dto, output) -> {
            postProcessed.add(output);
            return null;
        };
        manager.setPostProcessorRegistry(stage -> List.of(recorder));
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

    private MessageChannel channel() {
        return new MessageChannel() {
            @Override
            public boolean send(Message<?> message, long timeout) {
                messages.add(message.getPayload());
                return true;
            }
        };
    }

    @Test
    void commandsTravelAsEnvelopesOnTheChannel() {
        manager.setRunnablePublisher(new RunnableMessagePublisher(channel()));
        Run run = run("RUNNING");

        manager.perform(run, RunEvent.STOP.name());

        assertThat(messages).hasSize(1);
        RunnableOperation<?> operation = (RunnableOperation<?>) messages.get(0);
        assertThat(operation.getAction()).isEqualTo(RunnableAction.STOP);
        assertThat(operation.getId()).isEqualTo("r1");
        //dispatched on behalf of the run owner
        assertThat(operation.getRunnable().getUser()).isEqualTo("alice");
        assertThat(events).noneMatch(RunnableOperation.class::isInstance);
    }

    @Test
    void withoutChannelCommandsTravelAsEvents() {
        Run run = run("CREATED");

        manager.perform(run, RunEvent.RUN.name());

        List<RunnableOperation<?>> operations = events
            .stream()
            .filter(RunnableOperation.class::isInstance)
            .<RunnableOperation<?>>map(e -> (RunnableOperation<?>) e)
            .toList();
        assertThat(operations).hasSize(1);
        assertThat(operations.get(0).getAction()).isEqualTo(RunnableAction.RUN);
        assertThat(operations.get(0).getId()).isEqualTo("r1");
    }

    @Test
    void postProcessorsSeeTheRunnableNotTheEnvelope() {
        manager.setRunnablePublisher(new RunnableMessagePublisher(channel()));
        Run run = run("RUNNING");

        manager.perform(run, RunEvent.STOP.name());

        assertThat(postProcessed).hasSize(1).allMatch(o -> o instanceof TestRunnable);
        //and the envelope is restored for the dispatch
        assertThat(messages).hasSize(1).allMatch(o -> o instanceof RunnableOperation<?>);
    }
}
