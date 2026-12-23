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

package it.smartcommunitylabdhub.framework.k8s.config;

import io.kubernetes.client.openapi.ApiClient;
import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.framework.k8s.annotations.ConditionalOnKubernetes;
import it.smartcommunitylabdhub.commons.annotations.infrastructure.MonitorComponent;
import it.smartcommunitylabdhub.framework.k8s.infrastructure.monitor.K8sBaseMonitor;
import it.smartcommunitylabdhub.framework.k8s.infrastructure.watcher.K8sWatcher;
import it.smartcommunitylabdhub.framework.k8s.infrastructure.watcher.RefreshCoalescer;
import it.smartcommunitylabdhub.framework.k8s.kubernetes.K8sBuilderHelper;
import it.smartcommunitylabdhub.framework.k8s.kubernetes.K8sLabelHelper;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.annotation.Order;
import org.springframework.util.ClassUtils;

/**
 * Watchers: informers on our resources trigger the refresh of their runnables, without waiting for
 * the poll cycle
 */
@Configuration
@Slf4j
@Order(7)
@ConditionalOnKubernetes
@ConditionalOnProperty(name = "kubernetes.watchers.enabled", havingValue = "true", matchIfMissing = true)
public class K8sWatcherConfig {

    @Bean
    public K8sWatcher k8sWatcher(
        ApiClient apiClient,
        K8sLabelHelper k8sLabelHelper,
        ApplicationProperties applicationProperties,
        List<K8sBaseMonitor<?>> k8sMonitors,
        @Value("${kubernetes.namespace}") String namespace,
        @Value("${kubernetes.watchers.threads:2}") int threads,
        @Value("${kubernetes.watchers.quiet-delay:2}") int quietDelay,
        @Value("${kubernetes.watchers.max-delay:10}") int maxDelay,
        @Value("${kubernetes.watchers.retry-max-delay:300}") int retryMaxDelay
    ) {
        //monitors by framework label
        Map<String, K8sBaseMonitor<?>> monitors = new HashMap<>();
        for (K8sBaseMonitor<?> monitor : k8sMonitors) {
            MonitorComponent annotation = AnnotationUtils.findAnnotation(
                ClassUtils.getUserClass(monitor),
                MonitorComponent.class
            );
            if (annotation != null) {
                monitors.put(K8sBuilderHelper.sanitizeNames(annotation.framework()), monitor);
            }
        }

        //our resources only
        String labelSelector =
            "app.kubernetes.io/managed-by=" +
            K8sLabelHelper.NAME +
            ",app.kubernetes.io/part-of=" +
            K8sBuilderHelper.sanitizeNames(applicationProperties.getName());

        AtomicInteger counter = new AtomicInteger();
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(Math.max(1, threads), r -> {
            Thread t = new Thread(r);
            t.setName("k8s-watch-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        });

        RefreshCoalescer coalescer = new RefreshCoalescer(
            scheduler,
            Duration.ofSeconds(quietDelay),
            Duration.ofSeconds(maxDelay)
        );

        K8sWatcher watcher = new K8sWatcher(
            apiClient,
            namespace,
            labelSelector,
            k8sLabelHelper,
            monitors,
            scheduler,
            coalescer
        );
        watcher.setRetryMaxDelay(Duration.ofSeconds(retryMaxDelay));
        watcher.start();

        return watcher;
    }
}
