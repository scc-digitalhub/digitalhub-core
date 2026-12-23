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

package it.smartcommunitylabdhub.framework.k8s.infrastructure.k8s;

import com.fasterxml.jackson.core.type.TypeReference;
import io.kubernetes.client.custom.IntOrString;
import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.ApiException;
import io.kubernetes.client.openapi.apis.AppsV1Api;
import io.kubernetes.client.openapi.models.V1ConfigMap;
import io.kubernetes.client.openapi.models.V1Container;
import io.kubernetes.client.openapi.models.V1Deployment;
import io.kubernetes.client.openapi.models.V1DeploymentSpec;
import io.kubernetes.client.openapi.models.V1EnvFromSource;
import io.kubernetes.client.openapi.models.V1EnvVar;
import io.kubernetes.client.openapi.models.V1LabelSelector;
import io.kubernetes.client.openapi.models.V1ObjectMeta;
import io.kubernetes.client.openapi.models.V1PersistentVolumeClaim;
import io.kubernetes.client.openapi.models.V1PodSpec;
import io.kubernetes.client.openapi.models.V1PodTemplateSpec;
import io.kubernetes.client.openapi.models.V1ResourceRequirements;
import io.kubernetes.client.openapi.models.V1Secret;
import io.kubernetes.client.openapi.models.V1Service;
import io.kubernetes.client.openapi.models.V1ServicePort;
import io.kubernetes.client.openapi.models.V1ServiceSpec;
import io.kubernetes.client.openapi.models.V1Volume;
import io.kubernetes.client.openapi.models.V1VolumeMount;
import it.smartcommunitylabdhub.commons.annotations.infrastructure.FrameworkComponent;
import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.framework.k8s.exceptions.K8sFrameworkException;
import it.smartcommunitylabdhub.framework.k8s.model.K8sTemplate;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreServiceType;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreVolume;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnableState;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sServeRunnable;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

@Slf4j
@FrameworkComponent(framework = K8sServeFramework.FRAMEWORK)
public class K8sServeFramework extends K8sBaseFramework<K8sServeRunnable, V1Service> {

    public static final String FRAMEWORK = "k8sserve";
    private static final TypeReference<HashMap<String, Serializable>> typeRef = new TypeReference<
        HashMap<String, Serializable>
    >() {};

    private final AppsV1Api appsV1Api;

    private String initImage;
    private List<String> initCommand = null;

    private CoreServiceType serviceType = CoreServiceType.ClusterIP;

    public K8sServeFramework(ApiClient apiClient) {
        super(apiClient);
        appsV1Api = new AppsV1Api(apiClient);
    }

    @Autowired
    public void setInitImage(@Value("${kubernetes.init.image}") String initImage) {
        this.initImage = initImage;
    }

    @Autowired
    public void setInitCommand(@Value("${kubernetes.init.command}") String initCommand) {
        if (StringUtils.hasText(initCommand)) {
            this.initCommand = new LinkedList<>(
                Arrays.asList(StringUtils.commaDelimitedListToStringArray(initCommand))
            );
        }
    }

    @Autowired
    public void setServiceType(@Value("${kubernetes.service.type}") String serviceType) {
        if (StringUtils.hasText(serviceType)) {
            try {
                this.serviceType = CoreServiceType.valueOf(serviceType);
            } catch (IllegalArgumentException e) {
                log.error("Invalid service type: {}", serviceType);
                throw new IllegalArgumentException("Invalid service type: " + serviceType, e);
            }
        }
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        super.afterPropertiesSet();

        Assert.hasText(initImage, "init image should be set to a valid builder-tool image");

        //load templates
        this.templates = loadTemplates(K8sServeRunnable.class);

        //build default shared volume definition for context building
        if (k8sProperties.getSharedVolume() == null) {
            k8sProperties.setSharedVolume(
                new CoreVolume(CoreVolume.VolumeType.empty_dir, "/shared", "shared-dir", Map.of("sizeLimit", "100Mi"))
            );
        }
    }

    @Override
    public K8sServeRunnable run(K8sServeRunnable runnable) throws K8sFrameworkException {
        log.info("run for {}", runnable.getId());
        if (log.isTraceEnabled()) {
            log.trace("runnable: {}", runnable);
        }

        Map<String, Object> results = new HashMap<>();
        // Create a deployment from a Deployment+Service
        V1Deployment deployment = buildDeployment(runnable);

        //secrets
        V1Secret secret = buildRunSecret(runnable);
        if (secret != null) {
            storeRunSecret(secret);
            //clear data before storing
            results.put("secret", secret.stringData(Collections.emptyMap()).data(Collections.emptyMap()));
        }

        //configmap
        try {
            V1ConfigMap initConfigMap = buildInitConfigMap(runnable);
            if (initConfigMap != null) {
                log.info("create initConfigMap for {}", String.valueOf(initConfigMap.getMetadata().getName()));
                coreV1Api.createNamespacedConfigMap(namespace, initConfigMap, null, null, null, null);
                //clear data before storing
                results.put("configMap", initConfigMap.data(Collections.emptyMap()));
            }
        } catch (ApiException e) {
            log.error("Error with k8s: {}", e.getMessage());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }

        //pvcs
        List<V1PersistentVolumeClaim> pvcs = buildPersistentVolumeClaims(runnable);
        if (pvcs != null) {
            List<V1PersistentVolumeClaim> pvcsFinal = new ArrayList<>();
            for (V1PersistentVolumeClaim pvc : pvcs) {
                log.info("create pvc for {}", String.valueOf(pvc.getMetadata().getName()));
                try {
                    V1PersistentVolumeClaim v = coreV1Api.createNamespacedPersistentVolumeClaim(
                        namespace,
                        pvc,
                        null,
                        null,
                        null,
                        null
                    );
                    pvcsFinal.add(v);
                } catch (ApiException e) {
                    log.error("Error with k8s: {}", e.getMessage());
                    if (log.isTraceEnabled()) {
                        log.trace("k8s api response: {}", e.getResponseBody());
                    }

                    throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
                }
            }

            //store
            results.put("pvcs", pvcs);
        }

        //shared volumes
        List<V1PersistentVolumeClaim> sharedPvcs = buildSharedVolumeClaims(runnable);
        //shared volumes are already created, we check permissions
        if (sharedPvcs != null) {
            List<V1PersistentVolumeClaim> sharedPvcsFinal = new ArrayList<>();
            for (V1PersistentVolumeClaim pvc : sharedPvcs) {
                String pvcName = pvc.getMetadata().getName();
                try {
                    V1PersistentVolumeClaim v = coreV1Api.readNamespacedPersistentVolumeClaim(pvcName, namespace, null);
                    if (v == null) {
                        throw new K8sFrameworkException("Shared volume " + pvcName + " not found");
                    }

                    //check project label matches this runnable
                    Map.Entry<String, String> label = k8sLabelHelper.buildCoreLabel("project", runnable.getProject());
                    if (v != null && v.getMetadata() != null && v.getMetadata().getLabels() != null) {
                        if (!label.getValue().equals(v.getMetadata().getLabels().get(label.getKey()))) {
                            throw new K8sFrameworkException("Shared volume project mismatch");
                        }
                    } else {
                        throw new K8sFrameworkException("Shared volume " + pvcName + "invalid");
                    }

                    //keep updated definition
                    sharedPvcsFinal.add(v);
                } catch (ApiException e) {
                    log.error("Error with k8s: {}", e.getMessage());
                    if (log.isTraceEnabled()) {
                        log.trace("k8s api response: {}", e.getResponseBody());
                    }

                    throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
                }
            }

            //store
            results.put("sharedPvs", sharedPvcsFinal);
        }

        log.info("create deployment for {}", String.valueOf(deployment.getMetadata().getName()));
        deployment = create(deployment);
        results.put("deployment", deployment);

        //create the service
        V1Service service = build(runnable);
        log.info("create service for {}", String.valueOf(service.getMetadata().getName()));
        service = create(service);
        results.put("service", service);

        //check if additional names are specified
        if (runnable.getServiceNames() != null) {
            List<V1Service> additionalServices = new ArrayList<>();
            for (String serviceName : runnable.getServiceNames()) {
                //build service with additional name
                V1Service additionalService = build(runnable, serviceName);
                log.info("create additional service for {}", String.valueOf(additionalService.getMetadata().getName()));
                additionalService = createOrUpdate(additionalService);
                additionalServices.add(additionalService);
            }
            results.put("services", additionalServices);
        }

        //update state
        runnable.setState(K8sRunnableState.PENDING.name());

        if (!"disable".equals(collectResults)) {
            //update results
            try {
                runnable.setResults(
                    results
                        .entrySet()
                        .stream()
                        .collect(Collectors.toMap(Entry::getKey, e -> mapper.convertValue(e, typeRef)))
                );
            } catch (IllegalArgumentException e) {
                log.error("error reading k8s results: {}", e.getMessage());
            }
        }

        if (deployment != null && service != null) {
            runnable.setMessage(
                String.format(
                    "deployment %s created, service %s created",
                    deployment.getMetadata().getName(),
                    service.getMetadata().getName()
                )
            );
        }

        if (log.isTraceEnabled()) {
            log.trace("result: {}", runnable);
        }

        return runnable;
    }

    @Override
    public K8sServeRunnable delete(K8sServeRunnable runnable) throws K8sFrameworkException {
        log.info("delete for {}", runnable.getId());
        if (log.isTraceEnabled()) {
            log.trace("runnable: {}", runnable);
        }

        K8sFrameworkException exception = null;
        List<String> messages = new ArrayList<>();

        V1Deployment deployment;
        try {
            // Retrieve the deployment
            deployment = get(refDeployment(runnable));
        } catch (K8sFrameworkException e) {
            //missing means already deleted, any other failure is an error on the main resource
            if (!e.isNotFound()) {
                exception = e;
            }
            deployment = null;
        } catch (IllegalArgumentException e) {
            deployment = null;
        }

        if (deployment != null) {
            try {
                // Delete the deployment
                log.info("delete deployment for {}", String.valueOf(deployment.getMetadata().getName()));
                delete(deployment);
                messages.add(String.format("deployment %s deleted", deployment.getMetadata().getName()));
            } catch (K8sFrameworkException | NullPointerException e) {
                //collect but keep going
                log.error("error deleting deployment {}: {}", runnable.getId(), e.getMessage());
                exception = new K8sFrameworkException(e.getMessage());
            }
        }

        //secrets delete is idempotent, we can try to delete even if deployment is not found
        cleanRunSecret(runnable);

        //init config map
        try {
            String configMapName = initConfigName + "-" + runnable.getId();
            V1ConfigMap initConfigMap = coreV1Api.readNamespacedConfigMap(configMapName, namespace, null);
            if (initConfigMap != null) {
                coreV1Api.deleteNamespacedConfigMap(configMapName, namespace, null, null, null, null, null, null, null);
                messages.add(String.format("configMap %s deleted", configMapName));
            }
        } catch (ApiException | NullPointerException e) {
            //ignore, not existing or error
        }

        try {
            List<V1PersistentVolumeClaim> pvcs = buildPersistentVolumeClaims(runnable);
            if (pvcs != null) {
                for (V1PersistentVolumeClaim pvc : pvcs) {
                    String pvcName = pvc.getMetadata().getName();
                    try {
                        V1PersistentVolumeClaim v = coreV1Api.readNamespacedPersistentVolumeClaim(
                            pvcName,
                            namespace,
                            null
                        );
                        if (v != null) {
                            log.info("delete pvc for {}", String.valueOf(pvcName));

                            coreV1Api.deleteNamespacedPersistentVolumeClaim(
                                pvcName,
                                namespace,
                                null,
                                null,
                                null,
                                null,
                                null,
                                "Background",
                                null
                            );
                            messages.add(String.format("pvc %s deleted", pvcName));
                        }
                    } catch (ApiException e) {
                        log.debug("Error with k8s: {}", e.getMessage());
                        if (log.isTraceEnabled()) {
                            log.trace("k8s api response: {}", e.getResponseBody());
                        }
                        //don't propagate
                        // throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
                    }
                }
            }
        } catch (IllegalArgumentException re) {
            //don't propagate
            log.error("Error with k8s: {}", re.getMessage());
        }

        V1Service service = null;
        try {
            // Retrieve the service
            service = get(ref(runnable));
        } catch (K8sFrameworkException e) {
            //missing means already deleted, any other failure is an error on the main resource
            if (!e.isNotFound() && exception == null) {
                exception = e;
            }
        } catch (IllegalArgumentException e) {
            //skip
            log.debug("error deleting  services k8s results: {}", e.getMessage());
        }

        if (service != null) {
            //Delete the service
            log.info("delete service for {}", String.valueOf(service.getMetadata().getName()));
            delete(service);
            messages.add(String.format("service %s deleted", service.getMetadata().getName()));
        }

        //check if additional names are specified
        if (runnable.getServiceNames() != null) {
            for (String serviceName : runnable.getServiceNames()) {
                //build service with additional name
                try {
                    V1Service additionalService = get(ref(runnable, serviceName));
                    //check for label match to avoid removing services for different runs
                    if (
                        additionalService == null ||
                        additionalService.getMetadata() == null ||
                        additionalService.getMetadata().getLabels() == null ||
                        !runnable
                            .getId()
                            .equals(additionalService.getMetadata().getLabels().get("app.kubernetes.io/version"))
                    ) {
                        continue;
                    }

                    log.info(
                        "delete additional service for {}",
                        String.valueOf(additionalService.getMetadata().getName())
                    );
                    delete(additionalService);
                    messages.add(String.format("service %s deleted", additionalService.getMetadata().getName()));
                } catch (K8sFrameworkException | IllegalArgumentException e) {
                    //skip
                    log.debug("error deleting additional services k8s results: {}", e.getMessage());
                }
            }
        }

        if (!"keep".equals(collectResults)) {
            //update results
            try {
                runnable.setResults(Collections.emptyMap());
            } catch (IllegalArgumentException e) {
                log.error("error reading k8s results: {}", e.getMessage());
            }
        }

        //update state
        //deletion requested: the monitor confirms when the resources are gone
        runnable.setState(K8sRunnableState.DELETING.name());
        runnable.setMessage(String.join(", ", messages));

        if (log.isTraceEnabled()) {
            log.trace("result: {}", runnable);
        }

        if (exception != null) {
            throw exception;
        }

        return runnable;
    }

    @Override
    public K8sServeRunnable stop(K8sServeRunnable runnable) throws K8sFrameworkException {
        log.info("stop for {}", runnable.getId());
        if (log.isTraceEnabled()) {
            log.trace("runnable: {}", runnable);
        }

        //stop deployment
        V1Deployment deployment = get(buildDeployment(runnable));

        // if (deployment != null) {
        //     log.info("stop deployment for {}", String.valueOf(deployment.getMetadata().getName()));
        //     //stop by setting replicas to 0
        //     deployment.getSpec().setReplicas(0);
        //     deployment = apply(deployment);

        //    runnable.setMessage(String.format("deployment %s replicas set to 0", deployment.getMetadata().getName()));
        // }

        //stop by deleting
        // delete(deployment);
        runnable = delete(runnable);

        if (!"disable".equals(collectResults)) {
            //update results
            try {
                if (deployment != null) {
                    Map<String, Serializable> results = MapUtils.mergeMultipleMaps(
                        runnable.getResults(),
                        Map.of("deployment", mapper.convertValue(deployment, typeRef))
                    );

                    //clear pods if present
                    results.remove("pods");

                    //store
                    runnable.setResults(results);
                }
            } catch (IllegalArgumentException e) {
                log.error("error reading k8s results: {}", e.getMessage());
            }
        }

        //update state
        runnable.setState(K8sRunnableState.STOPPED.name());

        if (log.isTraceEnabled()) {
            log.trace("result: {}", runnable);
        }

        return runnable;
    }

    @Override
    public K8sServeRunnable resume(K8sServeRunnable runnable) throws K8sFrameworkException {
        log.info("resume for {}", runnable.getId());
        if (log.isTraceEnabled()) {
            log.trace("runnable: {}", runnable);
        }

        //resume deployment
        V1Deployment deployment = get(buildDeployment(runnable));
        if (deployment != null) {
            log.info("resume deployment for {}", String.valueOf(deployment.getMetadata().getName()));
            //resume by setting replicas as per spec
            int replicas = Optional.ofNullable(runnable.getReplicas()).orElse(1);
            deployment.getSpec().setReplicas(replicas);
            deployment = apply(deployment);

            runnable.setMessage(
                String.format("deployment %s replicas set to %d", deployment.getMetadata().getName(), replicas)
            );
        }

        if (!"disable".equals(collectResults)) {
            //update results
            try {
                if (deployment != null) {
                    Map<String, Serializable> results = MapUtils.mergeMultipleMaps(
                        runnable.getResults(),
                        Map.of("deployment", mapper.convertValue(deployment, typeRef))
                    );

                    //clear pods if present
                    results.remove("pods");

                    //store
                    runnable.setResults(results);
                }
            } catch (IllegalArgumentException e) {
                log.error("error reading k8s results: {}", e.getMessage());
            }
        }

        //update state
        runnable.setState(K8sRunnableState.RUNNING.name());

        if (log.isTraceEnabled()) {
            log.trace("result: {}", runnable);
        }

        return runnable;
    }

    /**
     * The service of the runnable by name only, never built: the name derives from runtime, task and id (or the
     * project and the suffix for additional services), so a runnable that can not be built (ex. unknown template)
     * is still resolved for delete and existence checks
     */
    public V1Service ref(K8sServeRunnable runnable) {
        return ref(runnable, null);
    }

    public V1Service ref(K8sServeRunnable runnable, @Nullable String serviceNameSuffix) {
        String serviceName =
            serviceNameSuffix == null
                ? k8sBuilderHelper.getServiceName(runnable.getRuntime(), runnable.getTask(), runnable.getId())
                : k8sBuilderHelper.getServiceName(runnable.getRuntime(), runnable.getProject(), serviceNameSuffix);
        return new V1Service().metadata(new V1ObjectMeta().name(serviceName).namespace(namespace));
    }

    public V1Service build(K8sServeRunnable runnable) throws K8sFrameworkException {
        return build(runnable, null);
    }

    public V1Service build(K8sServeRunnable runnable, @Nullable String serviceNameSuffix) throws K8sFrameworkException {
        log.debug("build for {}", runnable.getId());
        if (log.isTraceEnabled()) {
            log.trace("runnable: {}", runnable);
        }

        // Generate deploymentName and ContainerName
        String serviceName =
            serviceNameSuffix == null
                ? k8sBuilderHelper.getServiceName(runnable.getRuntime(), runnable.getTask(), runnable.getId())
                : k8sBuilderHelper.getServiceName(runnable.getRuntime(), runnable.getProject(), serviceNameSuffix);

        log.debug("build k8s service for {}", serviceName);

        //check template
        K8sTemplate<K8sServeRunnable> template = getTemplate(runnable.getTemplate());

        Map<String, String> labels = buildLabels(runnable);
        // Create the V1 service
        // TODO: the service definition contains a list of ports. service: { ports:[xxx,xxx,,xxx],.....}

        if (runnable.getServicePorts() == null || runnable.getServicePorts().isEmpty()) {
            log.warn("no service ports specified for {}", serviceName);
        }

        //build ports
        List<V1ServicePort> ports = Optional.ofNullable(runnable.getServicePorts())
            .map(list ->
                list
                    .stream()
                    .filter(p -> p.port() != null && p.targetPort() != null)
                    .map(p ->
                        new V1ServicePort()
                            .port(p.port())
                            .targetPort(new IntOrString(p.targetPort()))
                            .protocol("TCP")
                            .appProtocol(p.appProtocol() != null ? p.appProtocol().name() : null)
                            .name("port" + p.port())
                    )
                    .collect(Collectors.toList())
            )
            .orElse(null);

        // service type
        String type = Optional.ofNullable(runnable.getServiceType()).map(Enum::name).orElse(serviceType.name());

        //check template
        if (template != null) {
            K8sServeRunnable profile = template.getProfile();
            if (profile.getServicePorts() != null && !profile.getServicePorts().isEmpty()) {
                //override
                ports = profile
                    .getServicePorts()
                    .stream()
                    .filter(p -> p.port() != null && p.targetPort() != null)
                    .map(p ->
                        new V1ServicePort()
                            .port(p.port())
                            .targetPort(new IntOrString(p.targetPort()))
                            .protocol("TCP")
                            .name("port" + p.port())
                    )
                    .collect(Collectors.toList());
            }

            if (profile.getServiceType() != null) {
                //override
                type = profile.getServiceType().name();
            }
        }

        //build service spec, leveraging template
        V1ServiceSpec serviceSpec = Optional.ofNullable(template)
            .map(K8sTemplate::getService)
            .map(V1Service::getSpec)
            .orElse(new V1ServiceSpec());

        serviceSpec.type(type).ports(ports).selector(labels);
        V1ObjectMeta serviceMetadata = new V1ObjectMeta().name(serviceName).labels(labels);

        return new V1Service().metadata(serviceMetadata).spec(serviceSpec);
    }

    /*
     * K8s
     */

    public V1Service get(@NotNull V1Service service) throws K8sFrameworkException {
        Assert.notNull(service.getMetadata(), "metadata can not be null");

        try {
            String serviceName = service.getMetadata().getName();
            log.debug("get k8s service for {}", serviceName);

            return coreV1Api.readNamespacedService(serviceName, namespace, null);
        } catch (ApiException e) {
            log.info("Error with k8s: {}", e.getMessage());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    public V1Service create(V1Service service) throws K8sFrameworkException {
        Assert.notNull(service.getMetadata(), "metadata can not be null");

        try {
            String serviceName = service.getMetadata().getName();
            log.debug("create k8s service for {}", serviceName);

            return coreV1Api.createNamespacedService(namespace, service, null, null, null, null);
        } catch (ApiException e) {
            log.error("Error with k8s: {}", e.getMessage());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    public V1Service createOrUpdate(V1Service service) throws K8sFrameworkException {
        Assert.notNull(service.getMetadata(), "metadata can not be null");

        try {
            String serviceName = service.getMetadata().getName();
            log.debug("create or update k8s service for {}", serviceName);

            try {
                V1Service s = coreV1Api.readNamespacedService(serviceName, namespace, null);
                log.debug("replace k8s service for {}", s.getMetadata().getName());

                return coreV1Api.replaceNamespacedService(serviceName, namespace, service, null, null, null, null);
            } catch (ApiException e) {
                log.debug("create k8s service for {}", serviceName);

                return coreV1Api.createNamespacedService(namespace, service, null, null, null, null);
            }
        } catch (ApiException e) {
            log.error("Error with k8s: {}", e.getMessage());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    public void delete(V1Service service) throws K8sFrameworkException {
        // Delete also the Service
        try {
            Assert.notNull(service.getMetadata(), "metadata can not be null");

            String serviceName = service.getMetadata().getName();
            log.debug("delete k8s service for {}", serviceName);

            coreV1Api.deleteNamespacedService(serviceName, namespace, null, null, null, null, null, null, null);
        } catch (ApiException e) {
            log.error("Error with k8s: {}", e.getMessage());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    /*
     * K8s deployment
     */

    /**
     * The deployment of the runnable by name only, never built (see {@link #ref(K8sServeRunnable)})
     */
    public V1Deployment refDeployment(K8sServeRunnable runnable) {
        String deploymentName = k8sBuilderHelper.getDeploymentName(
            runnable.getRuntime(),
            runnable.getTask(),
            runnable.getId()
        );
        return new V1Deployment().metadata(new V1ObjectMeta().name(deploymentName).namespace(namespace));
    }

    public V1Deployment buildDeployment(K8sServeRunnable runnable) throws K8sFrameworkException {
        log.debug("build deployment for {}", runnable.getId());
        if (log.isTraceEnabled()) {
            log.trace("runnable: {}", runnable);
        }

        // Generate deploymentName and ContainerName
        String deploymentName = k8sBuilderHelper.getDeploymentName(
            runnable.getRuntime(),
            runnable.getTask(),
            runnable.getId()
        );
        String containerName = k8sBuilderHelper.getContainerName(
            runnable.getRuntime(),
            runnable.getTask(),
            runnable.getId()
        );

        log.debug("build k8s deployment for {}", deploymentName);

        //check template
        K8sTemplate<K8sServeRunnable> template = getTemplate(runnable.getTemplate());

        // Create labels for job
        Map<String, String> labels = buildLabels(runnable);

        // Create the Deployment metadata
        V1ObjectMeta metadata = new V1ObjectMeta().name(deploymentName).labels(labels);

        // Prepare environment variables for the Kubernetes job
        List<V1EnvFromSource> envFrom = buildEnvFrom(runnable);
        List<V1EnvVar> env = buildEnv(runnable);

        // Volumes to attach to the pod based on the volume spec with the additional volume_type
        List<V1Volume> volumes = buildVolumes(runnable);
        List<V1VolumeMount> volumeMounts = buildVolumeMounts(runnable);

        // resources
        V1ResourceRequirements resources = buildResources(runnable);

        //command params
        List<String> command = buildCommand(runnable);
        List<String> args = buildArgs(runnable);

        //image policy
        String imagePullPolicy =
            runnable.getImagePullPolicy() != null ? runnable.getImagePullPolicy().name() : defaultImagePullPolicy;

        // Build Container
        V1Container container = new V1Container()
            .name(containerName)
            .image(runnable.getImage())
            .imagePullPolicy(imagePullPolicy)
            .command(command)
            .args(args)
            .resources(resources)
            .volumeMounts(volumeMounts)
            .envFrom(envFrom)
            .env(env)
            .securityContext(buildSecurityContext(runnable));

        // Create a PodSpec for the container, leverage template if provided
        V1PodSpec podSpec = Optional.ofNullable(template)
            .map(K8sTemplate::getDeployment)
            .map(V1Deployment::getSpec)
            .map(V1DeploymentSpec::getTemplate)
            .map(V1PodTemplateSpec::getSpec)
            .orElse(new V1PodSpec());

        podSpec
            .containers(Collections.singletonList(container))
            .nodeSelector(buildNodeSelector(runnable))
            .affinity(buildAffinity(runnable))
            .tolerations(buildTolerations(runnable))
            .runtimeClassName(buildRuntimeClassName(runnable))
            .priorityClassName(buildPriorityClassName(runnable))
            .volumes(volumes)
            .restartPolicy("Always")
            .imagePullSecrets(buildImagePullSecrets(runnable))
            .securityContext(buildPodSecurityContext(runnable));

        //check if context build is required
        if (
            (runnable.getContextRefs() != null && !runnable.getContextRefs().isEmpty()) ||
            (runnable.getContextSources() != null && !runnable.getContextSources().isEmpty())
        ) {
            // Add Init container to the PodTemplateSpec
            // Build the Init Container
            V1Container initContainer = new V1Container()
                .name("init-container-" + runnable.getId())
                .image(initImage)
                .volumeMounts(
                    volumeMounts
                        .stream()
                        .filter(
                            v ->
                                k8sProperties.getSharedVolume().getMountPath().equals(v.getMountPath()) ||
                                initConfigMountPath.equals(v.getMountPath()) ||
                                initSecretsMountPath.equals(v.getMountPath())
                        )
                        .collect(Collectors.toList())
                )
                .resources(resources)
                .env(env)
                .envFrom(envFrom)
                .securityContext(buildSecurityContext(runnable))
                .command(initCommand);

            podSpec.setInitContainers(Collections.singletonList(initContainer));
        }

        // Create a PodTemplateSpec with the PodSpec
        V1PodTemplateSpec podTemplateSpec = new V1PodTemplateSpec().metadata(metadata).spec(podSpec);

        int replicas = Optional.ofNullable(runnable.getReplicas()).orElse(1);
        if (template != null && template.getProfile().getReplicas() != null) {
            //override with template
            replicas = template.getProfile().getReplicas().intValue();
        }

        //sanity check: replicas should be > 0
        if (replicas <= 0) {
            throw new K8sFrameworkException("replicas should be > 0");
        }

        // Create the deploymentSpec with the PodTemplateSpec, leveraging template
        V1DeploymentSpec deploymentSpec = Optional.ofNullable(template)
            .map(K8sTemplate::getDeployment)
            .map(V1Deployment::getSpec)
            .orElse(new V1DeploymentSpec());

        deploymentSpec.replicas(replicas).selector(new V1LabelSelector().matchLabels(labels)).template(podTemplateSpec);

        // Create the V1Deployment object with metadata and JobSpec
        return new V1Deployment().metadata(metadata).spec(deploymentSpec);
    }

    public V1Deployment apply(@NotNull V1Deployment deployment) throws K8sFrameworkException {
        Assert.notNull(deployment.getMetadata(), "metadata can not be null");
        Assert.notNull(deployment.getSpec(), "spec can not be null");

        try {
            String deploymentName = deployment.getMetadata().getName();
            log.debug("update k8s deployment for {}", deploymentName);

            return appsV1Api.replaceNamespacedDeployment(deploymentName, namespace, deployment, null, null, null, null);
        } catch (ApiException e) {
            log.error("Error with k8s: {}", e.getMessage());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    public V1Deployment get(@NotNull V1Deployment deployment) throws K8sFrameworkException {
        Assert.notNull(deployment.getMetadata(), "metadata can not be null");

        try {
            String deploymentName = deployment.getMetadata().getName();
            log.debug("get k8s deployment for {}", deploymentName);

            return appsV1Api.readNamespacedDeployment(deploymentName, namespace, null);
        } catch (ApiException e) {
            log.info("Error with k8s: {}", e.getResponseBody());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    public V1Deployment create(V1Deployment deployment) throws K8sFrameworkException {
        Assert.notNull(deployment.getMetadata(), "metadata can not be null");
        try {
            String deploymentName = deployment.getMetadata().getName();
            log.debug("create k8s deployment for {}", deploymentName);

            return appsV1Api.createNamespacedDeployment(namespace, deployment, null, null, null, null);
        } catch (ApiException e) {
            log.error("Error with k8s: {}", e.getResponseBody());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    public void delete(@NotNull V1Deployment deployment) throws K8sFrameworkException {
        Assert.notNull(deployment.getMetadata(), "metadata can not be null");
        try {
            String deploymentName = deployment.getMetadata().getName();
            log.debug("delete k8s deployment for {}", deploymentName);

            appsV1Api.deleteNamespacedDeployment(
                deploymentName,
                namespace,
                null,
                null,
                null,
                null,
                null,
                "Foreground",
                null
            );
        } catch (ApiException e) {
            log.error("Error with k8s: {}", e.getResponseBody());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }
}
