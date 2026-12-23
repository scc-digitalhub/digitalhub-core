/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.config;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.task.TaskDecorator;

/**
 * Tasks keep the trace of the thread submitting them: the trace only, never other thread state (the security context
 * is handed over explicitly where needed, a generic context propagation would carry it too). The current observation
 * of the submitting thread is current in the task too, so that observations opened later (ex. retries) continue it.
 *
 * Not a bean on purpose: Spring Boot applies TaskDecorator beans to the executors it configures.
 */
public class TracingTaskDecorator implements TaskDecorator {

    private final ObjectProvider<Tracer> tracerProvider;
    private final ObjectProvider<ObservationRegistry> observationRegistryProvider;

    public TracingTaskDecorator(
        ObjectProvider<Tracer> tracerProvider,
        ObjectProvider<ObservationRegistry> observationRegistryProvider
    ) {
        this.tracerProvider = tracerProvider;
        this.observationRegistryProvider = observationRegistryProvider;
    }

    @Override
    public Runnable decorate(Runnable task) {
        Tracer tracer = tracerProvider != null ? tracerProvider.getIfAvailable() : null;
        Runnable traced = tracer != null ? tracer.currentTraceContext().wrap(task) : task;

        ObservationRegistry registry = observationRegistryProvider != null
            ? observationRegistryProvider.getIfAvailable()
            : null;
        Observation current = registry != null ? registry.getCurrentObservation() : null;
        if (current == null) {
            return traced;
        }

        //the scope only: the observation is neither started nor stopped by the task
        return () -> {
            try (Observation.Scope scope = current.openScope()) {
                traced.run();
            }
        };
    }
}
