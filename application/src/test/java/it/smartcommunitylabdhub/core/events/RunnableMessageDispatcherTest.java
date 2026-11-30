/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.events;

import static org.assertj.core.api.Assertions.assertThat;

import it.smartcommunitylabdhub.commons.infrastructure.RunnableAction;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sJobRunnable;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sServeRunnable;
import it.smartcommunitylabdhub.runtimes.events.RunnableListener;
import it.smartcommunitylabdhub.runtimes.events.RunnableMessagePublisher;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.core.ResolvableTypeProvider;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;

/**
 * Commands reach the listener of their runnable type on both transports: the message channel and the
 * application event (testable without Spring messaging)
 */
class RunnableMessageDispatcherTest {

    static class Recorder<R extends K8sJobRunnable> implements RunnableListener<R>, ResolvableTypeProvider {

        final List<RunnableOperation<R>> received = new CopyOnWriteArrayList<>();
        private final Class<?> type;

        Recorder(Class<?> type) {
            this.type = type;
        }

        @Override
        public void listen(RunnableOperation<R> operation) {
            received.add(operation);
        }

        @Override
        public ResolvableType getResolvableType() {
            return ResolvableType.forClass(type);
        }
    }

    private Recorder<K8sJobRunnable> jobs;
    private RunnableMessageDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        jobs = new Recorder<>(K8sJobRunnable.class);
        dispatcher = new RunnableMessageDispatcher(List.of(jobs));
    }

    private static RunnableOperation<K8sJobRunnable> operation(RunnableAction action) {
        return RunnableOperation.of(action, K8sJobRunnable.builder().id("r1").project("prj").build());
    }

    @Test
    void channelDeliversTheEnvelopeToTheListener() {
        //publisher -> channel -> dispatcher, as wired by the application
        MessageChannel channel = new MessageChannel() {
            @Override
            @SuppressWarnings("unchecked")
            public boolean send(Message<?> message, long timeout) {
                dispatcher.receive((Message<RunnableOperation<?>>) message);
                return true;
            }
        };

        new RunnableMessagePublisher(channel).publish(operation(RunnableAction.STOP));

        assertThat(jobs.received).hasSize(1);
        assertThat(jobs.received.get(0).getAction()).isEqualTo(RunnableAction.STOP);
        assertThat(jobs.received.get(0).getId()).isEqualTo("r1");
    }

    @Test
    void eventDeliversTheEnvelopeToTheListener() {
        dispatcher.listen(operation(RunnableAction.DELETE));

        assertThat(jobs.received).hasSize(1);
        assertThat(jobs.received.get(0).getAction()).isEqualTo(RunnableAction.DELETE);
    }

    @Test
    void operationsWithoutListenerAreDropped() {
        dispatcher.listen(RunnableOperation.of(RunnableAction.RUN, K8sServeRunnable.builder().id("r2").build()));

        assertThat(jobs.received).isEmpty();
    }
}
