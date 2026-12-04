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

package it.smartcommunitylabdhub.framework.k8s.infrastructure.monitor;

import io.kubernetes.client.openapi.models.EventsV1Event;
import io.kubernetes.client.openapi.models.V1ContainerStateTerminated;
import io.kubernetes.client.openapi.models.V1ContainerStatus;
import io.kubernetes.client.openapi.models.V1Deployment;
import io.kubernetes.client.openapi.models.V1Pod;
import io.kubernetes.client.openapi.models.V1Service;
import it.smartcommunitylabdhub.commons.annotations.infrastructure.MonitorComponent;
import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.framework.k8s.annotations.ConditionalOnKubernetes;
import it.smartcommunitylabdhub.framework.k8s.exceptions.K8sFrameworkException;
import it.smartcommunitylabdhub.framework.k8s.infrastructure.k8s.K8sDeploymentFramework;
import it.smartcommunitylabdhub.framework.k8s.infrastructure.k8s.K8sServeFramework;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreLog;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnableState;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sServeRunnable;
import it.smartcommunitylabdhub.runtimes.store.RunnableStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

@Slf4j
@ConditionalOnKubernetes
@Component
@MonitorComponent(framework = K8sServeFramework.FRAMEWORK)
public class K8sServeMonitor extends K8sBaseMonitor<K8sServeRunnable> {

    private final K8sServeFramework serveFramework;
    //TODO remove
    private final K8sDeploymentFramework deploymentFramework;

    public K8sServeMonitor(
        RunnableStore<K8sServeRunnable> runnableStore,
        K8sServeFramework serveFramework,
        K8sDeploymentFramework deploymentFramework
    ) {
        super(runnableStore);
        Assert.notNull(deploymentFramework, "deployment framework is required");
        Assert.notNull(serveFramework, "serve framework is required");

        this.serveFramework = serveFramework;
        this.deploymentFramework = deploymentFramework;
    }

    @Override
    protected boolean exists(K8sServeRunnable runnable) throws K8sFrameworkException {
        //main resources of the runnable
        return found(() -> deploymentFramework.get(serveFramework.buildDeployment(runnable))) ||
            found(() -> serveFramework.get(serveFramework.build(runnable)));
    }

    @Override
    public K8sServeRunnable refresh(K8sServeRunnable runnable) {
        try {
            V1Deployment deployment = deploymentFramework.get(serveFramework.buildDeployment(runnable));
            V1Service service = serveFramework.get(serveFramework.build(runnable));

            // check status
            // if ERROR signal, otherwise let RUNNING
            if (deployment == null || service == null) {
                //defensive: the API throws on missing resources
                log.error("Missing deployment or service for {}", runnable.getId());
                runnable.setState(K8sRunnableState.ERROR.name());
                runnable.setError("Deployment or service missing");
                return runnable;
            }

            if (deployment.getStatus() == null || service.getStatus() == null) {
                //just created: status not known yet, check again next cycle
                log.debug("deployment or service {} has no status yet", runnable.getId());
                return runnable;
            }

            log.debug("deployment status: replicas {}", deployment.getStatus().getReadyReplicas());
            log.debug("service status: {}", service.getStatus());
            if (log.isTraceEnabled()) {
                log.trace("deployment status: {}", deployment.getStatus().toString());
            }

            //fetch events
            List<EventsV1Event> events = null;
            try {
                events = deploymentFramework.events(deployment);
                if (events != null) {
                    log.debug("Fetched {} events for deployment {}", events.size(), runnable.getId());
                    runnable.setEvents(new ArrayList<>(mapper.convertValue(events, arrayRef)));
                } else {
                    log.debug("No events found for deployment {}", runnable.getId());
                }
            } catch (IllegalArgumentException e) {
                log.error("error reading k8s events: {}", e.getMessage());
            }

            //try to fetch pods
            List<V1Pod> pods = null;
            try {
                log.debug(
                    "Collect pods for deployment {} for run {}",
                    deployment.getMetadata().getName(),
                    runnable.getId()
                );
                pods = deploymentFramework.pods(deployment);

                //collect events for pods as well
                if (pods != null) {
                    events = new ArrayList<>(events != null ? events : new ArrayList<>());
                    for (V1Pod pod : pods) {
                        try {
                            List<EventsV1Event> podEvents = deploymentFramework.events(pod);
                            if (podEvents != null && !podEvents.isEmpty()) {
                                log.debug("Adding {} events for pod {}", podEvents.size(), pod.getMetadata().getName());
                                events.addAll(podEvents);
                            }
                        } catch (K8sFrameworkException e1) {
                            log.error(
                                "error collecting events for pod {}: {}",
                                pod.getMetadata().getName(),
                                e1.getMessage()
                            );
                        }
                    }
                }

                //If we have pods, check if any is running
                if (K8sRunnableState.PENDING.name().equals(runnable.getState()) && pods != null) {
                    boolean running = pods
                        .stream()
                        .anyMatch(p -> p.getStatus() != null && "Running".equals(p.getStatus().getPhase()));

                    //also check for condition ready
                    boolean ready = pods
                        .stream()
                        .anyMatch(
                            p ->
                                p.getStatus() != null &&
                                p.getStatus().getConditions() != null &&
                                p
                                    .getStatus()
                                    .getConditions()
                                    .stream()
                                    .anyMatch(c -> "Ready".equals(c.getType()) && "True".equals(c.getStatus()))
                        );
                    if (running && ready) {
                        runnable.setState(K8sRunnableState.RUNNING.name());
                    }
                }
            } catch (K8sFrameworkException e1) {
                log.error("error collecting pods for deployment {}: {}", runnable.getId(), e1.getMessage());
            }

            //if number of retry on pods increases, stop
            if (pods != null) {
                boolean hasRestarts = pods
                    .stream()
                    .anyMatch(pod ->
                        Optional.ofNullable(pod.getStatus())
                            .map(status -> {
                                boolean initRestarts = Optional.ofNullable(status.getInitContainerStatuses())
                                    .map(s ->
                                        s
                                            .stream()
                                            .map(i -> i.getRestartCount())
                                            .anyMatch(r -> r > 1)
                                    )
                                    .orElse(false);

                                boolean restarts = Optional.ofNullable(status.getContainerStatuses())
                                    .map(s ->
                                        s
                                            .stream()
                                            .map(i -> i.getRestartCount())
                                            .anyMatch(r -> r > 1)
                                    )
                                    .orElse(false);

                                return initRestarts || restarts;
                            })
                            .orElse(false)
                    );

                // if RESTARTS signal, otherwise let RUNNING
                if (hasRestarts) {
                    // we observed multiple restarts, stop it
                    log.error("Multiple restarts observed {}", runnable.getId());
                    runnable.setState(K8sRunnableState.ERROR.name());
                    runnable.setError("Multiple pod restarts");

                    //try to collect logs for user debugging
                    String lastLogs = lastLogs(serveFramework, pods);
                    if (lastLogs != null && !lastLogs.isEmpty()) {
                        runnable.setError("Multiple pod restarts\n" + lastLogs);
                    }
                }
            }

            //if we have an error, check for container status
            if (K8sRunnableState.ERROR.name().equals(runnable.getState()) && pods != null) {
                for (V1Pod pod : pods) {
                    if (pod.getStatus() != null && pod.getStatus().getContainerStatuses() != null) {
                        for (V1ContainerStatus status : pod.getStatus().getContainerStatuses()) {
                            if (status.getState() != null && status.getState().getTerminated() != null) {
                                V1ContainerStateTerminated terminated = status.getState().getTerminated();

                                StringBuilder containerError = new StringBuilder();
                                if (terminated.getMessage() != null) {
                                    containerError.append(terminated.getMessage());
                                }

                                if (terminated.getExitCode() != null) {
                                    containerError.append(" exitCode: ").append(terminated.getExitCode()).append(", ");
                                }

                                if (terminated.getReason() != null) {
                                    containerError.append(" reason: ").append(terminated.getReason()).append(", ");
                                }

                                runnable.setError("Container error: " + containerError);
                            }
                        }
                    }
                }

                //try to collect logs for user debugging
                String lastLogs = lastLogs(serveFramework, pods);
                if (lastLogs != null && !lastLogs.isEmpty()) {
                    String err = runnable.getError() != null ? runnable.getError() + "\n" + lastLogs : lastLogs;
                    runnable.setError(err);
                }
            }

            //check additional services
            List<V1Service> additionalServices = new ArrayList<>();
            if (runnable.getServiceNames() != null) {
                for (String serviceName : runnable.getServiceNames()) {
                    try {
                        //build service with additional name
                        V1Service additionalService = serveFramework.build(runnable, serviceName);
                        additionalService = serveFramework.get(additionalService);
                        if (additionalService == null || additionalService.getStatus() == null) {
                            // something is missing, skip
                        } else {
                            //check labels match: if not, this was externally updated and does not belong to this runnable
                            if (
                                additionalService
                                    .getMetadata()
                                    .getLabels()
                                    .entrySet()
                                    .containsAll(service.getMetadata().getLabels().entrySet())
                            ) {
                                //keep it
                                additionalServices.add(additionalService);
                            }
                        }
                    } catch (K8sFrameworkException e1) {
                        //skip on error
                    }
                }
            }

            if (events != null) {
                runnable.setEvents(new ArrayList<>(mapper.convertValue(events, arrayRef)));
            }

            if (!"disable".equals(collectResults)) {
                //update results
                try {
                    runnable.setResults(
                        MapUtils.mergeMultipleMaps(
                            runnable.getResults(),
                            Map.of(
                                "deployment",
                                mapper.convertValue(deployment, typeRef),
                                "service",
                                mapper.convertValue(service, typeRef),
                                "services",
                                additionalServices != null
                                    ? mapper.convertValue(additionalServices, arrayRef)
                                    : new ArrayList<>(),
                                "pods",
                                pods != null ? mapper.convertValue(pods, arrayRef) : new ArrayList<>()
                            )
                        )
                    );
                } catch (IllegalArgumentException e) {
                    log.error("error reading k8s results: {}", e.getMessage());
                }
            }

            if (Boolean.TRUE.equals(collectLogs)) {
                //collect logs, optional
                try {
                    log.debug(
                        "Collect logs for deployment {} for run {}",
                        deployment.getMetadata().getName(),
                        runnable.getId()
                    );
                    //TODO add sinceTime when available
                    runnable.setLogs(deploymentFramework.logs(deployment));
                } catch (K8sFrameworkException e1) {
                    log.error("error collecting logs for {}: {}", runnable.getId(), e1.getMessage());
                }
            }

            if (Boolean.TRUE.equals(collectMetrics)) {
                //collect metrics, optional
                try {
                    log.debug(
                        "Collect metrics for deployment {} for run {}",
                        deployment.getMetadata().getName(),
                        runnable.getId()
                    );
                    runnable.setMetrics(deploymentFramework.metrics(deployment));
                } catch (K8sFrameworkException e1) {
                    log.error("error collecting metrics for {}: {}", runnable.getId(), e1.getMessage());
                }
            }
        } catch (K8sFrameworkException e) {
            // Set Runnable to ERROR state
            runnable.setState(K8sRunnableState.ERROR.name());
            runnable.setError(e.toError());
        }

        return runnable;
    }
}
