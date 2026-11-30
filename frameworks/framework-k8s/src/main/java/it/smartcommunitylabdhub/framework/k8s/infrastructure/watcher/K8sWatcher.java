/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.framework.k8s.infrastructure.watcher;

import io.kubernetes.client.common.KubernetesObject;
import io.kubernetes.client.informer.ResourceEventHandler;
import io.kubernetes.client.informer.SharedIndexInformer;
import io.kubernetes.client.informer.SharedInformerFactory;
import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.apis.AppsV1Api;
import io.kubernetes.client.openapi.apis.BatchV1Api;
import io.kubernetes.client.openapi.apis.CoreV1Api;
import io.kubernetes.client.openapi.models.V1Deployment;
import io.kubernetes.client.openapi.models.V1DeploymentList;
import io.kubernetes.client.openapi.models.V1Job;
import io.kubernetes.client.openapi.models.V1JobList;
import io.kubernetes.client.openapi.models.V1Pod;
import io.kubernetes.client.openapi.models.V1PodList;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.framework.k8s.infrastructure.monitor.K8sBaseMonitor;
import it.smartcommunitylabdhub.framework.k8s.kubernetes.K8sLabelHelper;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.util.Assert;

/**
 * Watch our resources (pods, jobs, deployments matching our labels) and refresh the runnable they
 * belong to, without waiting for the next poll.
 *
 * One shared informer per resource kind, for every framework. Events are signals, not data: the run
 * and framework labels select the runnable and its monitor, which refreshes it in full. Refreshes are
 * coalesced per runnable; a busy runnable is retried later.
 */
@Slf4j
public class K8sWatcher implements DisposableBean {

    private static final String RUN_LABEL = "run";
    private static final String FRAMEWORK_LABEL = "framework";

    private final ApiClient apiClient;
    private final String namespace;
    private final String labelSelector;
    private final K8sLabelHelper labelHelper;
    //monitors by framework label
    private final Map<String, K8sBaseMonitor<?>> monitors;
    private final ScheduledExecutorService scheduler;
    private final RefreshCoalescer coalescer;

    private SharedInformerFactory factory;

    public K8sWatcher(
        @NotNull ApiClient apiClient,
        @NotNull String namespace,
        @NotNull String labelSelector,
        @NotNull K8sLabelHelper labelHelper,
        @NotNull Map<String, K8sBaseMonitor<?>> monitors,
        @NotNull ScheduledExecutorService scheduler,
        @NotNull RefreshCoalescer coalescer
    ) {
        Assert.notNull(apiClient, "api client is required");
        Assert.hasText(namespace, "namespace is required");
        Assert.hasText(labelSelector, "label selector is required");
        Assert.notNull(labelHelper, "label helper is required");
        Assert.notNull(monitors, "monitors are required");
        Assert.notNull(scheduler, "scheduler is required");
        Assert.notNull(coalescer, "coalescer is required");

        this.apiClient = apiClient;
        this.namespace = namespace;
        this.labelSelector = labelSelector;
        this.labelHelper = labelHelper;
        this.monitors = Map.copyOf(monitors);
        this.scheduler = scheduler;
        this.coalescer = coalescer;
    }

    public synchronized void start() {
        if (factory != null) {
            return;
        }

        log.info("watch pods, jobs, deployments in {} with labels {} for {}", namespace, labelSelector, monitors.keySet());
        //named threads: one per informer, plus event processing
        AtomicInteger counter = new AtomicInteger();
        factory = new SharedInformerFactory(
            apiClient,
            Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r);
                t.setName("k8s-informer-" + counter.incrementAndGet());
                t.setDaemon(true);
                return t;
            })
        );

        CoreV1Api coreApi = new CoreV1Api(apiClient);
        BatchV1Api batchApi = new BatchV1Api(apiClient);
        AppsV1Api appsApi = new AppsV1Api(apiClient);

        register(
            factory.sharedIndexInformerFor(
                p ->
                    coreApi.listNamespacedPodCall(
                        namespace,
                        null,
                        null,
                        null,
                        null,
                        labelSelector,
                        null,
                        p.resourceVersion,
                        null,
                        null,
                        p.timeoutSeconds,
                        p.watch,
                        null
                    ),
                V1Pod.class,
                V1PodList.class
            )
        );

        register(
            factory.sharedIndexInformerFor(
                p ->
                    batchApi.listNamespacedJobCall(
                        namespace,
                        null,
                        null,
                        null,
                        null,
                        labelSelector,
                        null,
                        p.resourceVersion,
                        null,
                        null,
                        p.timeoutSeconds,
                        p.watch,
                        null
                    ),
                V1Job.class,
                V1JobList.class
            )
        );

        register(
            factory.sharedIndexInformerFor(
                p ->
                    appsApi.listNamespacedDeploymentCall(
                        namespace,
                        null,
                        null,
                        null,
                        null,
                        labelSelector,
                        null,
                        p.resourceVersion,
                        null,
                        null,
                        p.timeoutSeconds,
                        p.watch,
                        null
                    ),
                V1Deployment.class,
                V1DeploymentList.class
            )
        );

        factory.startAllRegisteredInformers();
    }

    public synchronized void stop() {
        if (factory != null) {
            log.info("stop watching resources in {}", namespace);
            factory.stopAllRegisteredInformers();
            factory = null;
        }
    }

    @Override
    public void destroy() {
        stop();
        scheduler.shutdownNow();
    }

    private <T extends KubernetesObject> void register(SharedIndexInformer<T> informer) {
        informer.addEventHandler(
            new ResourceEventHandler<T>() {
                @Override
                public void onAdd(T obj) {
                    signal(obj);
                }

                @Override
                public void onUpdate(T oldObj, T newObj) {
                    signal(newObj);
                }

                @Override
                public void onDelete(T obj, boolean deletedFinalStateUnknown) {
                    //gone resources confirm deletes
                    signal(obj);
                }
            }
        );
    }

    private void signal(KubernetesObject obj) {
        if (obj == null || obj.getMetadata() == null || obj.getMetadata().getLabels() == null) {
            return;
        }

        Map<String, String> labels = labelHelper.extractCoreLabels(obj.getMetadata().getLabels());
        String id = labels.get(RUN_LABEL);
        String framework = labels.get(FRAMEWORK_LABEL);
        if (id == null || framework == null) {
            return;
        }

        K8sBaseMonitor<?> monitor = monitors.get(framework);
        if (monitor == null) {
            log.trace("no monitor for framework {}, skip {} {}", framework, obj.getKind(), obj.getMetadata().getName());
            return;
        }

        log.trace("{} {} changed, refresh runnable {}", obj.getKind(), obj.getMetadata().getName(), id);
        coalescer.signal(id, () -> refresh(monitor, id));
    }

    private boolean refresh(K8sBaseMonitor<?> monitor, String id) {
        try {
            return monitor.monitor(id);
        } catch (StoreException e) {
            log.error("error refreshing runnable {}: {}", id, e.getMessage());
            //nothing to retry: the poller will
            return true;
        }
    }
}
