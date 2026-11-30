package it.smartcommunitylabdhub.runtimes.events;

import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;

/**
 * Receiver of the commands for a runnable type (actor): performs the operation and publishes the outcome
 */
public interface RunnableListener<R extends RunRunnable> {
    void listen(RunnableOperation<R> operation);
}
