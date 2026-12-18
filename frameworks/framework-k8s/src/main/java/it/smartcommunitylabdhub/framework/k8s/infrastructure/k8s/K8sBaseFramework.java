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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.kubernetes.client.Metrics;
import io.kubernetes.client.common.KubernetesObject;
import io.kubernetes.client.custom.PodMetrics;
import io.kubernetes.client.custom.Quantity;
import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.ApiException;
import io.kubernetes.client.openapi.apis.CoreV1Api;
import io.kubernetes.client.openapi.apis.EventsV1Api;
import io.kubernetes.client.openapi.models.EventsV1Event;
import io.kubernetes.client.openapi.models.EventsV1EventList;
import io.kubernetes.client.openapi.models.V1Affinity;
import io.kubernetes.client.openapi.models.V1Capabilities;
import io.kubernetes.client.openapi.models.V1ConfigMap;
import io.kubernetes.client.openapi.models.V1ConfigMapVolumeSource;
import io.kubernetes.client.openapi.models.V1ContainerStatus;
import io.kubernetes.client.openapi.models.V1EnvFromSource;
import io.kubernetes.client.openapi.models.V1EnvVar;
import io.kubernetes.client.openapi.models.V1LocalObjectReference;
import io.kubernetes.client.openapi.models.V1ObjectMeta;
import io.kubernetes.client.openapi.models.V1PersistentVolumeClaim;
import io.kubernetes.client.openapi.models.V1PersistentVolumeClaimSpec;
import io.kubernetes.client.openapi.models.V1Pod;
import io.kubernetes.client.openapi.models.V1PodList;
import io.kubernetes.client.openapi.models.V1PodSecurityContext;
import io.kubernetes.client.openapi.models.V1ResourceRequirements;
import io.kubernetes.client.openapi.models.V1SeccompProfile;
import io.kubernetes.client.openapi.models.V1Secret;
import io.kubernetes.client.openapi.models.V1SecretEnvSource;
import io.kubernetes.client.openapi.models.V1SecretVolumeSource;
import io.kubernetes.client.openapi.models.V1SecurityContext;
import io.kubernetes.client.openapi.models.V1Toleration;
import io.kubernetes.client.openapi.models.V1Volume;
import io.kubernetes.client.openapi.models.V1VolumeMount;
import io.kubernetes.client.openapi.models.V1VolumeResourceRequirements;
import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.commons.infrastructure.Framework;
import it.smartcommunitylabdhub.commons.utils.MapUtils;
import it.smartcommunitylabdhub.framework.k8s.config.KubernetesProperties;
import it.smartcommunitylabdhub.framework.k8s.exceptions.K8sFrameworkException;
import it.smartcommunitylabdhub.framework.k8s.jackson.KubernetesMapper;
import it.smartcommunitylabdhub.framework.k8s.kubernetes.K8sBuilderHelper;
import it.smartcommunitylabdhub.framework.k8s.kubernetes.K8sLabelHelper;
import it.smartcommunitylabdhub.framework.k8s.kubernetes.K8sSecretHelper;
import it.smartcommunitylabdhub.framework.k8s.model.ContextRef;
import it.smartcommunitylabdhub.framework.k8s.model.ContextSource;
import it.smartcommunitylabdhub.framework.k8s.model.K8sTemplate;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreLabel;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreLog;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreMetric;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreNodeSelector;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreResourceDefinition;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreVolume;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreVolume.VolumeType;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnable;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnableState;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternUtils;
import org.springframework.lang.Nullable;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

@Slf4j
public abstract class K8sBaseFramework<
    T extends K8sRunnable,
    K extends KubernetesObject
> implements Framework<T>, InitializingBean {

    public static final String DEFAULT_TEMPLATE = "default";
    public static final float DEFAULT_MEM_TOLERATION = 1.1f;
    public static final int MIN_MEM = 64 * 1024 * 1024; //64Mi

    //custom object mapper with mixIn for IntOrString
    protected static final ObjectMapper mapper = KubernetesMapper.OBJECT_MAPPER;

    protected final CoreV1Api coreV1Api;
    protected final Metrics metricsApi;

    protected ApplicationProperties applicationProperties;
    protected ResourceLoader resourceLoader;

    protected KubernetesProperties k8sProperties;

    //TODO move all props to bean
    protected String namespace;
    protected String registrySecret;

    protected String initConfigName = "init-config";
    protected String initConfigMountPath = "/init-config-map";
    protected String initSecretsName = "init-secrets";
    protected String initSecretsMountPath = "/secrets";

    //default  value
    protected String defaultImagePullPolicy = "IfNotPresent";

    protected boolean disableRoot = false;
    protected String seccompProfile = "RuntimeDefault";

    protected CoreResourceDefinition cpuRequestResourceDefinition = new CoreResourceDefinition("cpu", null);
    protected CoreResourceDefinition cpuLimitResourceDefinition = new CoreResourceDefinition("cpu", null);
    protected CoreResourceDefinition memRequestResourceDefinition = new CoreResourceDefinition(
        "memory",
        String.valueOf(MIN_MEM)
    );
    protected CoreResourceDefinition memLimitResourceDefinition = new CoreResourceDefinition("memory", null);
    protected Float memResourceToleration = DEFAULT_MEM_TOLERATION;
    protected CoreResourceDefinition gpuLimitResourceDefinition = new CoreResourceDefinition();
    protected CoreResourceDefinition pvcRequestResourceDefinition = new CoreResourceDefinition("storage", null);
    protected CoreResourceDefinition pvcLimitResourceDefinition = new CoreResourceDefinition("storage", null);
    protected String pvcStorageClass;
    protected String workflowPvcStorageClass;
    protected String workflowPvcAccessMode;
    protected CoreResourceDefinition ephemeralRequestResourceDefinition = new CoreResourceDefinition(
        "ephemeral-storage",
        null
    );
    protected CoreResourceDefinition ephemeralLimitResourceDefinition = new CoreResourceDefinition(
        "ephemeral-storage",
        null
    );

    protected List<String> templateKeys = Collections.emptyList();

    protected Map<String, K8sTemplate<T>> templates = Collections.emptyMap();

    protected Boolean collectLogs;
    protected Boolean collectMetrics;
    protected String collectResults = "default";

    protected String version;
    protected K8sBuilderHelper k8sBuilderHelper;
    protected K8sSecretHelper k8sSecretHelper;
    protected K8sLabelHelper k8sLabelHelper;

    protected K8sBaseFramework(ApiClient apiClient) {
        Assert.notNull(apiClient, "k8s api client is required");
        coreV1Api = new CoreV1Api(apiClient);
        metricsApi = new Metrics(apiClient);
    }

    @Autowired
    public void setResourceLoader(ResourceLoader resourceLoader) {
        this.resourceLoader = resourceLoader;
    }

    @Autowired
    public void setApplicationProperties(ApplicationProperties applicationProperties) {
        this.applicationProperties = applicationProperties;
    }

    @Autowired
    public void setK8sProperties(KubernetesProperties k8sProperties) {
        this.k8sProperties = k8sProperties;
    }

    @Autowired
    public void setInitConfigName(@Value("${kubernetes.init.name}") String initConfigName) {
        this.initConfigName = initConfigName;
    }

    @Autowired
    public void setInitConfigMountPath(@Value("${kubernetes.init.mount-path}") String initConfigMountPath) {
        this.initConfigMountPath = initConfigMountPath;
    }

    @Autowired
    public void setInitSecretsName(@Value("${kubernetes.secrets.name}") String initSecretsName) {
        this.initSecretsName = initSecretsName;
    }

    @Autowired
    public void setInitSecretsMountPath(@Value("${kubernetes.secrets.mount-path}") String initSecretsMountPath) {
        this.initSecretsMountPath = initSecretsMountPath;
    }

    @Autowired
    public void setCollectLogs(@Value("${kubernetes.logs}") Boolean collectLogs) {
        this.collectLogs = collectLogs;
    }

    @Autowired
    public void setCollectMetrics(@Value("${kubernetes.metrics}") Boolean collectMetrics) {
        this.collectMetrics = collectMetrics;
    }

    @Autowired
    public void setCollectResults(@Value("${kubernetes.results}") String collectResults) {
        this.collectResults = collectResults;
    }

    public void setCpuRequestResourceDefinition(CoreResourceDefinition cpuResourceDefinition) {
        this.cpuRequestResourceDefinition = cpuResourceDefinition;
    }

    public void setCpuLimitResourceDefinition(CoreResourceDefinition cpuLimitResourceDefinition) {
        this.cpuLimitResourceDefinition = cpuLimitResourceDefinition;
    }

    @Autowired
    public void setCpuRequestsResourceDefinition(
        @Value("${kubernetes.resources.cpu.requests}") String cpuResourceDefinition
    ) {
        if (StringUtils.hasText(cpuResourceDefinition)) {
            this.cpuRequestResourceDefinition.setValue(cpuResourceDefinition);
        }
    }

    @Autowired
    public void setCpuLimitsResourceDefinition(
        @Value("${kubernetes.resources.cpu.limits}") String cpuResourceDefinition
    ) {
        if (StringUtils.hasText(cpuResourceDefinition)) {
            this.cpuLimitResourceDefinition.setValue(cpuResourceDefinition);
        }
    }

    @Autowired
    public void setDisableRoot(@Value("${kubernetes.security.disable-root}") Boolean disableRoot) {
        if (disableRoot != null) {
            this.disableRoot = disableRoot.booleanValue();
        }
    }

    @Autowired
    public void setSeccompProfile(@Value("${kubernetes.security.seccomp-profile}") String seccompProfile) {
        this.seccompProfile = seccompProfile;
    }

    @Autowired
    public void setImagePullPolicy(@Value("${kubernetes.image-pull-policy}") String imagePullPolicy) {
        this.defaultImagePullPolicy = imagePullPolicy;
    }

    public void setMemRequestResourceDefinition(CoreResourceDefinition memResourceDefinition) {
        this.memRequestResourceDefinition = memResourceDefinition;
    }

    public void setMemLimitResourceDefinition(CoreResourceDefinition memLimitResourceDefinition) {
        this.memLimitResourceDefinition = memLimitResourceDefinition;
    }

    @Autowired
    public void setMemRequestsResourceDefinition(
        @Value("${kubernetes.resources.mem.requests}") String memResourceDefinition
    ) {
        if (StringUtils.hasText(memResourceDefinition)) {
            //check request is a valid measure for memory
            Quantity q = Quantity.fromString(memResourceDefinition);
            if (q.getNumber().compareTo(new BigDecimal(MIN_MEM)) >= 0) {
                this.memRequestResourceDefinition.setValue(memResourceDefinition);
            } else {
                log.warn("Memory requests must be at least {} bytes", MIN_MEM);
            }
        } else {
            log.warn("Memory requests not set, removing default value");
            this.memRequestResourceDefinition.setValue(null);
        }
    }

    @Autowired
    public void setMemLimitsResourceDefinition(
        @Value("${kubernetes.resources.mem.limits}") String memResourceDefinition
    ) {
        if (StringUtils.hasText(memResourceDefinition)) {
            //check request is a valid measure for memory
            Quantity q = Quantity.fromString(memResourceDefinition);
            if (q.getNumber().compareTo(new BigDecimal(MIN_MEM)) >= 0) {
                this.memLimitResourceDefinition.setValue(memResourceDefinition);
            } else {
                log.warn("Memory limits must be at least {} bytes", MIN_MEM);
            }
        }
    }

    @Autowired
    public void setMemResourceToleration(@Value("${kubernetes.resources.mem.toleration}") Float memResourceToleration) {
        if (memResourceToleration != null && memResourceToleration > 1) {
            this.memResourceToleration = memResourceToleration;
        }
    }

    public void setPvcRequestResourceDefinition(CoreResourceDefinition pvcResourceDefinition) {
        this.pvcRequestResourceDefinition = pvcResourceDefinition;
    }

    public void setPvcLimitResourceDefinition(CoreResourceDefinition pvcLimitResourceDefinition) {
        this.pvcLimitResourceDefinition = pvcLimitResourceDefinition;
    }

    @Autowired
    public void setPvcRequestsResourceDefinition(
        @Value("${kubernetes.resources.pvc.requests}") String pvcResourceDefinition
    ) {
        if (StringUtils.hasText(pvcResourceDefinition)) {
            this.pvcRequestResourceDefinition.setValue(pvcResourceDefinition);
        }
    }

    @Autowired
    public void setPvcLimitsResourceDefinition(
        @Value("${kubernetes.resources.pvc.limits}") String pvcResourceDefinition
    ) {
        if (StringUtils.hasText(pvcResourceDefinition)) {
            this.pvcLimitResourceDefinition.setValue(pvcResourceDefinition);
        }
    }

    @Autowired
    public void setPvcStorageClass(@Value("${kubernetes.resources.pvc.storage-class}") String pvcStorageClass) {
        if (StringUtils.hasText(pvcStorageClass)) {
            this.pvcStorageClass = pvcStorageClass;
        }
    }

    @Autowired
    public void setWorkflowPvcStorageClass(
        @Value("${kubernetes.resources.workflow.storage-class}") String pvcStorageClass
    ) {
        if (StringUtils.hasText(pvcStorageClass)) {
            this.workflowPvcStorageClass = pvcStorageClass;
        }
    }

    @Autowired
    public void setWorkflowPvcAccessMode(@Value("${kubernetes.resources.workflow.access-mode}") String pvcAccessMode) {
        this.workflowPvcAccessMode = pvcAccessMode;
    }

    public void setEphemeralRequestResourceDefinition(CoreResourceDefinition ephemeralResourceDefinition) {
        this.ephemeralRequestResourceDefinition = ephemeralResourceDefinition;
    }

    public void setEphemeralLimitResourceDefinition(CoreResourceDefinition ephemeralLimitResourceDefinition) {
        this.ephemeralLimitResourceDefinition = ephemeralLimitResourceDefinition;
    }

    @Autowired
    public void setEphemeralRequestsResourceDefinition(
        @Value("${kubernetes.resources.ephemeral.requests}") String ephemeralResourceDefinition
    ) {
        if (StringUtils.hasText(ephemeralResourceDefinition)) {
            this.ephemeralRequestResourceDefinition.setValue(ephemeralResourceDefinition);
        }
    }

    @Autowired
    public void setEphemeralLimitsResourceDefinition(
        @Value("${kubernetes.resources.ephemeral.limits}") String ephemeralResourceDefinition
    ) {
        if (StringUtils.hasText(ephemeralResourceDefinition)) {
            this.ephemeralLimitResourceDefinition.setValue(ephemeralResourceDefinition);
        }
    }

    public void setGpuLimitResourceDefinition(CoreResourceDefinition gpuLimitResourceDefinition) {
        this.gpuLimitResourceDefinition = gpuLimitResourceDefinition;
    }

    @Autowired
    public void setGpuResourceKey(@Value("${kubernetes.resources.gpu.key}") String gpuResourceKey) {
        if (StringUtils.hasText(gpuResourceKey)) {
            this.gpuLimitResourceDefinition.setKey(gpuResourceKey);
        }
    }

    @Autowired
    public void setNamespace(@Value("${kubernetes.namespace}") String namespace) {
        this.namespace = namespace;
    }

    @Autowired
    public void setRegistrySecret(@Value("${kubernetes.registry-secret}") String secret) {
        this.registrySecret = secret;
    }

    @Autowired
    public void setTemplates(@Value("${kubernetes.templates}") List<String> templates) {
        this.templateKeys = templates;
    }

    @Autowired
    public void setVersion(@Value("${application.version}") String version) {
        this.version = version;
    }

    @Autowired
    public void setK8sBuilderHelper(K8sBuilderHelper k8sBuilderHelper) {
        this.k8sBuilderHelper = k8sBuilderHelper;
    }

    @Autowired
    public void setK8sSecretHelper(K8sSecretHelper k8sSecretHelper) {
        this.k8sSecretHelper = k8sSecretHelper;
    }

    @Autowired
    public void setK8sLabelHelper(K8sLabelHelper k8sLabelHelper) {
        this.k8sLabelHelper = k8sLabelHelper;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        Assert.notNull(k8sBuilderHelper, "k8s helper is required");
        Assert.notNull(k8sSecretHelper, "k8s secret helper is required");
        Assert.notNull(k8sLabelHelper, "k8s label helper is required");
        Assert.notNull(k8sProperties, "k8s properties required");
        Assert.notNull(namespace, "k8s namespace required");
        Assert.notNull(version, "k8s version required");
    }

    protected Map<String, K8sTemplate<T>> loadTemplates(Class<T> clazz) {
        //load templates if provided
        Map<String, K8sTemplate<T>> results = new HashMap<>();
        if (resourceLoader != null && templateKeys != null) {
            templateKeys.forEach(k -> {
                //check if we received a bare path and fix
                String path = k;
                if (!path.startsWith("classpath:") && !path.startsWith("file:")) {
                    path = "file:" + k;
                }

                if (path.endsWith("/")) {
                    // folder: discover *.yaml, *.yml, *.json files
                    ResourcePatternResolver resolver = ResourcePatternUtils.getResourcePatternResolver(resourceLoader);
                    String[] patterns = { path + "*.yaml", path + "*.yml", path + "*.json" };
                    for (String pattern : patterns) {
                        try {
                            Resource[] discovered = resolver.getResources(pattern);
                            for (Resource res : discovered) {
                                K8sTemplate<T> t = loadTemplate(res, clazz);
                                if (t != null) {
                                    results.put(t.getId(), t);
                                }
                            }
                        } catch (IOException e) {
                            log.error("Error discovering templates in {}: {}", path, e.getMessage());
                        }
                    }
                } else {
                    K8sTemplate<T> t = loadTemplate(resourceLoader.getResource(path), clazz);
                    if (t != null) {
                        results.put(t.getId(), t);
                    }
                }
            });
        }

        return results;
    }

    protected K8sTemplate<T> loadTemplate(Resource res, Class<T> clazz) {
        try {
            log.debug("Read template from {}", res);
            K8sTemplate<T> t = KubernetesMapper.readTemplate(res.getContentAsString(StandardCharsets.UTF_8), clazz);

            if (log.isTraceEnabled()) {
                log.trace("Template result {}:\n {}", t.getId(), t);
            }

            //TODO validate template via smartValidator
            return t;
        } catch (IOException | ClassCastException | IllegalArgumentException e) {
            //skip
            log.error("Error loading template {}: {}", res, e.getMessage());
            return null;
        }
    }

    protected K8sTemplate<T> getTemplate(String templateId) {
        if (StringUtils.hasText(templateId)) {
            if (!templates.containsKey(templateId)) {
                throw new IllegalArgumentException("Template " + templateId + " not found");
            }

            //use template
            return templates.get(templateId);
        } else if (templates.containsKey(DEFAULT_TEMPLATE)) {
            //use default template
            return templates.get(DEFAULT_TEMPLATE);
        }

        //no template found
        return null;
    }

    /*
     * Framework methods
     */

    @Override
    public T stop(T runnable) throws K8sFrameworkException {
        if (runnable != null) {
            log.info("destroy objects for runnable {}", runnable.getId());
            //TODO collect or rebuild objects
            // destroy(runnable);

            runnable.setState(K8sRunnableState.STOPPED.name());
        }
        return runnable;
    }

    @Override
    public T resume(T runnable) throws K8sFrameworkException {
        //not resumable by default
        return null;
    }

    public abstract K build(T runnable) throws K8sFrameworkException;

    public abstract K get(K obj) throws K8sFrameworkException;

    /*
     * K8s methods
     */

    public List<EventsV1Event> events(KubernetesObject object) throws K8sFrameworkException {
        if (object == null || object.getMetadata() == null) {
            return null;
        }

        String fieldSelector = "regarding.name=" + object.getMetadata().getName();
        try {
            EventsV1Api eventsApi = new EventsV1Api(coreV1Api.getApiClient());
            EventsV1EventList events = eventsApi.listNamespacedEvent(
                namespace,
                null,
                null,
                null,
                fieldSelector,
                null,
                null,
                null,
                null,
                null,
                null,
                null
            );

            return events.getItems();
        } catch (ApiException e) {
            log.error("Error with k8s: {}", e.getMessage());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    public List<V1Pod> pods(K object) throws K8sFrameworkException {
        if (object == null || object.getMetadata() == null) {
            return null;
        }

        //fetch labels to select pods
        //assume pods have the same labels as their parent
        //can be overridden downstream
        String label = "app.kubernetes.io/instance";
        String labelValue = Optional.ofNullable(object.getMetadata().getLabels())
            .map(m -> m.get(label))
            .orElse(null);
        if (labelValue == null) {
            //no selectors available
            return null;
        }

        String labelSelector = "app.kubernetes.io/instance=" + labelValue;
        try {
            log.debug("load pods for {}", labelSelector);
            V1PodList pods = coreV1Api.listNamespacedPod(
                namespace,
                null,
                null,
                null,
                null,
                labelSelector,
                null,
                null,
                null,
                null,
                null,
                null
            );

            return pods.getItems();
        } catch (ApiException e) {
            log.error("Error with k8s: {}", e.getMessage());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    //TODO support sinceTime when implemented by api
    //https://github.com/kubernetes-client/java/issues/2648
    // public Map<String, String> logs(K object, @Nullable Long sinceTime) throws K8sFrameworkException {

    public List<CoreLog> logs(K object) throws K8sFrameworkException {
        if (object == null || object.getMetadata() == null) {
            return null;
        }

        if (Boolean.TRUE != collectLogs) {
            return Collections.emptyList();
        }

        if (object.getMetadata().getName() != null) {
            log.debug("collect logs for {}", object.getMetadata().getName());
        }

        List<V1Pod> pods = pods(object);
        return logs(pods);
    }

    public List<CoreLog> logs(List<V1Pod> pods) throws K8sFrameworkException {
        List<CoreLog> logs = new ArrayList<>();
        for (V1Pod p : pods) {
            if (p.getMetadata() != null && p.getStatus() != null) {
                String pod = p.getMetadata().getName();

                log.debug("collect logs for pod {}", pod);

                //read init-containers first
                if (p.getStatus().getInitContainerStatuses() != null) {
                    List<V1ContainerStatus> containers = p.getStatus().getInitContainerStatuses();

                    for (V1ContainerStatus c : containers) {
                        try {
                            log.debug("collect logs for init container {} in pod {}", c.getName(), pod);

                            String log = coreV1Api.readNamespacedPodLog(
                                pod,
                                namespace,
                                c.getName(),
                                Boolean.FALSE,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null
                            );

                            String id = c.getContainerID() != null ? URI.create(c.getContainerID()).getHost() : null;

                            logs.add(new CoreLog(pod, log, c.getName(), namespace, id));
                        } catch (ApiException e) {
                            //catch and skip this container's logs
                            log.error("Error with k8s: {}", e.getMessage());
                            if (log.isTraceEnabled()) {
                                log.trace("k8s api response: {}", e.getResponseBody());
                            }
                        }
                    }
                }

                //read container
                if (p.getStatus().getContainerStatuses() != null) {
                    List<V1ContainerStatus> containers = p.getStatus().getContainerStatuses();
                    for (V1ContainerStatus c : containers) {
                        try {
                            log.debug("collect logs for container {} in pod {}", c.getName(), pod);

                            String log = coreV1Api.readNamespacedPodLog(
                                pod,
                                namespace,
                                c.getName(),
                                Boolean.FALSE,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null
                            );

                            String id = c.getContainerID() != null ? URI.create(c.getContainerID()).getHost() : null;

                            logs.add(new CoreLog(pod, log, c.getName(), namespace, id));
                        } catch (ApiException e) {
                            //catch and skip this container's logs
                            log.error("Error with k8s: {}", e.getMessage());
                            if (log.isTraceEnabled()) {
                                log.trace("k8s api response: {}", e.getResponseBody());
                            }
                        }
                    }
                }
            }
        }

        if (log.isTraceEnabled()) {
            log.trace("collected logs: {}", logs);
        }

        return logs;
    }

    public List<CoreMetric> metrics(K object) throws K8sFrameworkException {
        if (object == null || object.getMetadata() == null) {
            return null;
        }

        if (Boolean.TRUE != collectMetrics) {
            return Collections.emptyList();
        }

        try {
            List<CoreMetric> metrics = new ArrayList<>();
            List<V1Pod> pods = pods(object);

            List<PodMetrics> podMetrics = metricsApi.getPodMetrics(namespace).getItems();

            for (V1Pod p : pods) {
                if (p.getMetadata() != null && p.getStatus() != null) {
                    String pod = p.getMetadata().getName();

                    PodMetrics metric = podMetrics
                        .stream()
                        .filter(m -> pod.equals(m.getMetadata().getName()))
                        .findFirst()
                        .orElse(null);

                    if (metric != null && metric.getContainers() != null) {
                        metrics.add(
                            new CoreMetric(
                                pod,
                                metric.getContainers(),
                                metric.getTimestamp(),
                                metric.getWindow(),
                                namespace
                            )
                        );
                    }
                }
            }

            return metrics;
        } catch (ApiException e) {
            log.error("Error with k8s: {}", e.getMessage());
            if (log.isTraceEnabled()) {
                log.trace("k8s api response: {}", e.getResponseBody());
            }

            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    /*
     * Builder helpers
     * TODO move to a base builder class
     */
    protected Map<String, String> buildLabels(T runnable) {
        // Create base labels
        Map<String, String> baseLabels = k8sLabelHelper.buildBaseLabels(runnable);

        //build template labels when defined
        Map<String, String> templateLabels = new HashMap<>();
        K8sTemplate<T> template = getTemplate(runnable.getTemplate());

        if (template != null) {
            //inject template id as core label
            templateLabels.put(k8sLabelHelper.buildCoreLabel("template"), template.getId());

            if (
                template.getProfile() != null &&
                template.getProfile().getLabels() != null &&
                !template.getProfile().getLabels().isEmpty()
            ) {
                //inject template labels
                for (CoreLabel l : template.getProfile().getLabels()) {
                    templateLabels.putIfAbsent(l.name(), K8sBuilderHelper.sanitizeNames(l.value()));
                }
            }
        }

        Map<String, String> labels = MapUtils.mergeMultipleMaps(templateLabels, baseLabels);

        //append user-defined labels with no override
        if (runnable.getLabels() != null && !runnable.getLabels().isEmpty()) {
            labels = new HashMap<>(labels);
            for (CoreLabel l : runnable.getLabels()) {
                labels.putIfAbsent(l.name(), K8sBuilderHelper.sanitizeNames(l.value()));
            }
        }

        return labels;
    }

    @SuppressWarnings("null")
    protected List<V1EnvVar> buildEnv(T runnable) {
        //shared envs
        List<V1EnvVar> sharedEnvs = k8sBuilderHelper.getV1EnvVar();

        //shared secrets
        List<V1EnvVar> secretEnvs = k8sSecretHelper.getV1EnvVar();

        // function specific envs
        // NOTE: core envs and secrets take priority, user envs with the same name are dropped
        List<V1EnvVar> functionEnvs = runnable
            .getEnvs()
            .stream()
            .map(env -> new V1EnvVar().name(env.name()).value(env.value()))
            .collect(Collectors.toList());

        //merge all avoiding duplicates
        Map<String, V1EnvVar> envs = new HashMap<>();
        //shared have the priority
        sharedEnvs.forEach(e -> envs.putIfAbsent(e.getName(), e));
        secretEnvs.forEach(e -> envs.putIfAbsent(e.getName(), e));
        functionEnvs.forEach(e -> envs.putIfAbsent(e.getName(), e));

        return envs.values().stream().toList();
    }

    protected List<V1EnvFromSource> buildEnvFrom(T runnable) {
        //mount configmap and secret as env sources
        List<V1EnvFromSource> envVarsFrom = new LinkedList<>();

        //secrets
        V1Secret secret = buildRunSecret(runnable);
        if (secret != null && secret.getMetadata() != null && secret.getMetadata().getName() != null) {
            envVarsFrom.add(
                new V1EnvFromSource().secretRef(new V1SecretEnvSource().name(secret.getMetadata().getName()))
            );
        }

        //TODO evaluate configuration into configmap

        return envVarsFrom;
    }

    protected List<V1Volume> buildVolumes(T runnable) throws K8sFrameworkException {
        // Volumes to attach to the pod based on the volume spec with the additional volume_type
        List<V1Volume> volumes = new LinkedList<>();
        if (runnable.getVolumes() != null) {
            runnable
                .getVolumes()
                .forEach(volumeMap -> {
                    V1Volume volume = k8sBuilderHelper.getVolume(runnable.getId(), volumeMap);
                    if (volume != null) {
                        volumes.add(volume);
                    }
                });
        }

        //volumes defined in template
        K8sRunnable template = Optional.ofNullable(getTemplate(runnable.getTemplate()))
            .map(K8sTemplate::getProfile)
            .orElse(null);

        if (template != null && template.getVolumes() != null) {
            template
                .getVolumes()
                .forEach(volumeMap -> {
                    V1Volume volume = k8sBuilderHelper.getVolume(runnable.getId(), volumeMap);
                    if (volume != null) {
                        volumes.add(volume);
                    }
                });
        }
        //check if context build volume is required
        if (
            (runnable.getContextRefs() != null && !runnable.getContextRefs().isEmpty()) ||
            (runnable.getContextSources() != null && !runnable.getContextSources().isEmpty())
        ) {
            //build shared context dir if missing and defined
            if (
                (k8sProperties.getSharedVolume() != null && runnable.getVolumes() == null) ||
                runnable
                    .getVolumes()
                    .stream()
                    .noneMatch(v -> k8sProperties.getSharedVolume().getMountPath().equals(v.getMountPath()))
            ) {
                //use framework definition
                V1Volume volume = k8sBuilderHelper.getVolume(runnable.getId(), k8sProperties.getSharedVolume());
                volumes.add(volume);
            }
        }

        //check if init config volume is required
        V1ConfigMap initConfigMap = buildInitConfigMap(runnable);
        if (initConfigMap != null) {
            // build config map volume with fixed definition
            V1Volume volume = new V1Volume().name(initConfigName);
            volume.configMap(new V1ConfigMapVolumeSource().name(initConfigMap.getMetadata().getName()));
            volumes.add(volume);
        }

        //check if secret volume is required
        V1Secret secret = buildRunSecret(runnable);
        if (secret != null) {
            V1Volume volume = new V1Volume().name(initSecretsName);
            volume.secret(new V1SecretVolumeSource().secretName(secret.getMetadata().getName()));
            volumes.add(volume);
        }

        //also support oci images/artifacts from contextRefs as volumes
        if (runnable.getContextRefs() != null && !runnable.getContextRefs().isEmpty()) {
            runnable
                .getContextRefs()
                .forEach(cr -> {
                    if (cr.getSource() != null && cr.getSource().startsWith("oci://")) {
                        //parse source as URI and fetch image name
                        String imageName = cr.getSource().substring("oci://".length());
                        CoreVolume cv = CoreVolume.builder()
                            .name(K8sBuilderHelper.sanitizeNames(imageName))
                            .volumeType(VolumeType.image)
                            .spec(Map.of("image", imageName))
                            .build();
                        V1Volume volume = k8sBuilderHelper.getVolume(runnable.getId(), cv);
                        if (volume != null) {
                            volumes.add(volume);
                        }
                    }
                });
        }

        //post-process
        volumes.forEach(v -> {
            //inject labels when supported
            if (v.getEphemeral() != null && v.getEphemeral().getVolumeClaimTemplate() != null) {
                V1ObjectMeta meta =
                    v.getEphemeral().getVolumeClaimTemplate().getMetadata() != null
                        ? v.getEphemeral().getVolumeClaimTemplate().getMetadata()
                        : new V1ObjectMeta();

                Map<String, String> labels = MapUtils.mergeMultipleMaps(buildLabels(runnable), meta.getLabels());
                meta.setLabels(labels);
                v.getEphemeral().getVolumeClaimTemplate().setMetadata(meta);
            }
        });

        return volumes;
    }

    protected List<V1VolumeMount> buildVolumeMounts(T runnable) throws K8sFrameworkException {
        // Volumes to attach to the pod based on the volume spec with the additional volume_type
        List<V1VolumeMount> volumeMounts = new LinkedList<>();
        if (runnable.getVolumes() != null) {
            runnable
                .getVolumes()
                .forEach(volumeMap -> {
                    V1VolumeMount mount = k8sBuilderHelper.getVolumeMount(volumeMap);
                    if (mount != null) {
                        volumeMounts.add(mount);
                    }
                });
        }

        //volumes defined in template
        K8sRunnable template = Optional.ofNullable(getTemplate(runnable.getTemplate()))
            .map(K8sTemplate::getProfile)
            .orElse(null);

        if (template != null && template.getVolumes() != null) {
            template
                .getVolumes()
                .forEach(volumeMap -> {
                    V1VolumeMount mount = k8sBuilderHelper.getVolumeMount(volumeMap);
                    if (mount != null) {
                        volumeMounts.add(mount);
                    }
                });
        }

        //check if context build volume is required
        if (
            (runnable.getContextRefs() != null && !runnable.getContextRefs().isEmpty()) ||
            (runnable.getContextSources() != null && !runnable.getContextSources().isEmpty())
        ) {
            //build shared context dir if missing and defined
            if (
                (k8sProperties.getSharedVolume() != null && runnable.getVolumes() == null) ||
                runnable
                    .getVolumes()
                    .stream()
                    .noneMatch(v -> k8sProperties.getSharedVolume().getMountPath().equals(v.getMountPath()))
            ) {
                //use framework definition
                V1VolumeMount sharedMount = k8sBuilderHelper.getVolumeMount(k8sProperties.getSharedVolume());
                volumeMounts.add(sharedMount);
            }

            //process additional mounts for context sources if defined
            if (runnable.getContextSources() != null) {
                runnable
                    .getContextSources()
                    .forEach(cs -> {
                        if (StringUtils.hasText(cs.getMountPath())) {
                            //add additional mount for this context source
                            V1VolumeMount mount = new V1VolumeMount()
                                .name(initConfigName)
                                .mountPath(cs.getMountPath())
                                .subPath(
                                    Base64.getUrlEncoder().withoutPadding().encodeToString(cs.getName().getBytes())
                                );
                            volumeMounts.add(mount);
                        }
                    });
            }
        }

        //check if init config volume is required
        V1ConfigMap initConfigMap = buildInitConfigMap(runnable);
        if (initConfigMap != null) {
            // Create config map volume mount with fixed definition
            V1VolumeMount configMapMount = new V1VolumeMount().name(initConfigName).mountPath(initConfigMountPath);
            volumeMounts.add(configMapMount);
        }

        //check if secret volume is required
        V1Secret secret = buildRunSecret(runnable);
        if (secret != null) {
            // Create secret volume mount with fixed definition
            V1VolumeMount secretMount = new V1VolumeMount().name(initSecretsName).mountPath(initSecretsMountPath);
            volumeMounts.add(secretMount);
        }

        //also support oci images/artifacts from contextRefs as volumes
        if (runnable.getContextRefs() != null && !runnable.getContextRefs().isEmpty()) {
            runnable
                .getContextRefs()
                .forEach(cr -> {
                    if (cr.getSource() != null && cr.getSource().startsWith("oci://") && cr.getDestination() != null) {
                        //parse source as URI and fetch image name
                        String imageName = cr.getSource().substring("oci://".length());
                        CoreVolume cv = CoreVolume.builder()
                            .name(K8sBuilderHelper.sanitizeNames(imageName))
                            .volumeType(VolumeType.image)
                            .spec(Map.of("image", imageName))
                            .mountPath(cr.getDestination())
                            .build();
                        V1VolumeMount mount = k8sBuilderHelper.getVolumeMount(cv);
                        if (mount != null) {
                            volumeMounts.add(mount);
                        }
                    }
                });
        }

        return volumeMounts;
    }

    protected V1ResourceRequirements buildResources(T runnable) {
        V1ResourceRequirements resources = new V1ResourceRequirements();

        // template overrides user request
        K8sRunnable template = Optional.ofNullable(getTemplate(runnable.getTemplate()))
            .map(K8sTemplate::getProfile)
            .orElse(null);

        //translate requests
        Map<String, Quantity> requests = new HashMap<>();
        if (runnable.getResources() != null && runnable.getResources().getRequests() != null) {
            //copy all definitions
            runnable
                .getResources()
                .getRequests()
                .stream()
                .filter(r -> r != null)
                .forEach(req -> {
                    if (StringUtils.hasText(req.getKey()) && StringUtils.hasText(req.getValue())) {
                        //add as-is
                        requests.put(req.getKey(), Quantity.fromString(req.getValue()));
                    }
                });
        }

        if (template != null && template.getResources() != null && template.getResources().getRequests() != null) {
            template
                .getResources()
                .getRequests()
                .stream()
                .filter(r -> r != null)
                .forEach(req -> {
                    if (StringUtils.hasText(req.getKey()) && StringUtils.hasText(req.getValue())) {
                        //add as-is
                        requests.put(req.getKey(), Quantity.fromString(req.getValue()));
                    }
                });
        }

        //defaults if defined and missing
        List<CoreResourceDefinition> defaultRequests = List.of(
            cpuRequestResourceDefinition,
            memRequestResourceDefinition,
            ephemeralRequestResourceDefinition
        );

        defaultRequests
            .stream()
            .filter(r -> r != null)
            .forEach(req -> {
                if (StringUtils.hasText(req.getKey()) && StringUtils.hasText(req.getValue())) {
                    //add if missing
                    requests.putIfAbsent(req.getKey(), Quantity.fromString(req.getValue()));
                }
            });

        resources.setRequests(requests);

        //limits are either in template or calculated
        Map<String, Quantity> limits = new HashMap<>();
        if (template != null && template.getResources() != null && template.getResources().getLimits() != null) {
            template
                .getResources()
                .getLimits()
                .stream()
                .filter(r -> r != null)
                .forEach(req -> {
                    if (StringUtils.hasText(req.getKey()) && StringUtils.hasText(req.getValue())) {
                        //add as-is
                        limits.put(req.getKey(), Quantity.fromString(req.getValue()));
                    }
                });
        }

        //set default when missing

        //CPU
        //TODO evaluate auto-calculation based on factor
        if (!limits.containsKey("cpu")) {
            if (StringUtils.hasText(cpuLimitResourceDefinition.getValue())) {
                limits.putIfAbsent("cpu", Quantity.fromString(cpuLimitResourceDefinition.getValue()));
            } else if (requests.containsKey("cpu")) {
                //set equal to request when missing
                limits.put("cpu", requests.get("cpu"));
            }
        }

        //MEM
        if (!limits.containsKey("memory")) {
            if (requests.containsKey("memory") && memResourceToleration != null) {
                BigDecimal ml = requests
                    .get("memory")
                    .getNumber()
                    .multiply(new BigDecimal(memResourceToleration))
                    .setScale(0, RoundingMode.UP);
                limits.put("memory", new Quantity(ml, requests.get("memory").getFormat()));
            } else if (memLimitResourceDefinition.getValue() != null) {
                //merge if missing
                limits.putIfAbsent("memory", Quantity.fromString(memLimitResourceDefinition.getValue()));
            }
        }

        //GPU
        if (
            StringUtils.hasText(gpuLimitResourceDefinition.getKey()) &&
            requests.containsKey(gpuLimitResourceDefinition.getKey())
        ) {
            //set as limit when defined in request and missing because for GPU they must match
            limits.putIfAbsent(gpuLimitResourceDefinition.getKey(), requests.get(gpuLimitResourceDefinition.getKey()));
        }

        //EPHEMERAL STORAGE
        if (StringUtils.hasText(ephemeralLimitResourceDefinition.getValue())) {
            limits.putIfAbsent("ephemeral-storage", Quantity.fromString(ephemeralLimitResourceDefinition.getValue()));
        }

        resources.setLimits(limits);

        //     //cpu
        //     Optional
        //         .ofNullable(res.getCpu())
        //         .ifPresent(cpu -> {
        //             if (cpu.getRequests() != null) {
        //                 requests.put("cpu", cpu.getRequests());
        //             }
        //             if (cpu.getLimits() != null) {
        //                 limits.put("cpu", cpu.getLimits());
        //             }
        //         });

        //     //mem
        //     Optional
        //         .ofNullable(res.getMem())
        //         .ifPresent(mem -> {
        //             if (mem.getRequests() != null) {
        //                 requests.put("memory", mem.getRequests());
        //             }
        //             if (mem.getLimits() != null) {
        //                 limits.put("memory", mem.getLimits());
        //             }
        //         });

        //     //gpu
        //     Optional
        //         .ofNullable(res.getGpu())
        //         .ifPresent(cpu -> {
        //             if (gpuResourceKey != null && res.getGpu().getRequests() != null) {
        //                 requests.put(gpuResourceKey, res.getGpu().getRequests());
        //             }
        //             if (gpuResourceKey != null && res.getGpu().getLimits() != null) {
        //                 limits.put(gpuResourceKey, res.getGpu().getLimits());
        //             }
        //         });

        //     resources.setRequests(k8sBuilderHelper.convertResources(requests));
        //     resources.setLimits(k8sBuilderHelper.convertResources(limits));
        // }
        // K8sRunnable template = null;
        // if (StringUtils.hasText(runnable.getTemplate()) && templates.containsKey(runnable.getTemplate())) {
        //     //add template
        //     template = templates.get(runnable.getTemplate()).getProfile();
        // } else if (templates.containsKey(DEFAULT_TEMPLATE)) {
        //     //use default template
        //     template = templates.get(DEFAULT_TEMPLATE).getProfile();
        // }

        // if (template != null && template.getResources() != null) {
        //     //override *all* definitions if set
        //     //translate requests and limits
        //     CoreResource res = template.getResources();
        //     Map<String, String> requests = new HashMap<>();
        //     Map<String, String> limits = new HashMap<>();

        //     //cpu
        //     Optional
        //         .ofNullable(res.getCpu())
        //         .ifPresent(cpu -> {
        //             if (cpu.getRequests() != null) {
        //                 requests.put("cpu", cpu.getRequests());
        //             }
        //             if (cpu.getLimits() != null) {
        //                 limits.put("cpu", cpu.getLimits());
        //             }
        //         });

        //     //mem
        //     Optional
        //         .ofNullable(res.getMem())
        //         .ifPresent(mem -> {
        //             if (mem.getRequests() != null) {
        //                 requests.put("memory", mem.getRequests());
        //             }
        //             if (mem.getLimits() != null) {
        //                 limits.put("memory", mem.getLimits());
        //             }
        //         });

        //     //gpu
        //     Optional
        //         .ofNullable(res.getGpu())
        //         .ifPresent(cpu -> {
        //             if (gpuResourceKey != null && res.getGpu().getRequests() != null) {
        //                 requests.put(gpuResourceKey, res.getGpu().getRequests());
        //             }
        //             if (gpuResourceKey != null && res.getGpu().getLimits() != null) {
        //                 limits.put(gpuResourceKey, res.getGpu().getLimits());
        //             }
        //         });

        //     resources.setRequests(k8sBuilderHelper.convertResources(requests));
        //     resources.setLimits(k8sBuilderHelper.convertResources(limits));
        // }

        //default resources fallback
        // Map<String, Quantity> requests = resources.getRequests() == null
        //     ? new HashMap<>()
        //     : new HashMap<>(resources.getRequests());

        // if (cpuRequestResourceDefinition.getRequests() != null) {
        //     //merge if missing
        //     requests.putIfAbsent("cpu", Quantity.fromString(cpuRequestResourceDefinition.getRequests()));
        // }

        // if (memRequestResourceDefinition.getRequests() != null) {
        //     //merge if missing
        //     requests.putIfAbsent("memory", Quantity.fromString(memRequestResourceDefinition.getRequests()));
        // }

        // if (ephemeralRequestResourceDefinition.getRequests() != null) {
        //     //merge if set
        //     requests.putIfAbsent(
        //         "ephemeral-storage",
        //         Quantity.fromString(ephemeralRequestResourceDefinition.getRequests())
        //     );
        // }

        // // resources.setRequests(requests);

        // //default limits
        // Map<String, Quantity> limits = resources.getLimits() == null
        //     ? new HashMap<>()
        //     : new HashMap<>(resources.getLimits());

        // //cpu: either user specified, or admin specified, or none
        // if (cpuRequestResourceDefinition.getLimits() != null) {
        //     //merge if missing
        //     limits.putIfAbsent("cpu", Quantity.fromString(cpuRequestResourceDefinition.getLimits()));
        // }

        // //mem: either user specified, or auto-calculated, or admin specified, or none
        // if (!limits.containsKey("memory")) {
        //     if (requests.containsKey("memory") && memResourceToleration != null) {
        //         BigDecimal ml = requests
        //             .get("memory")
        //             .getNumber()
        //             .multiply(new BigDecimal(memResourceToleration))
        //             .setScale(0, RoundingMode.UP);
        //         limits.put("memory", new Quantity(ml, requests.get("memory").getFormat()));
        //     } else if (memRequestResourceDefinition.getLimits() != null) {
        //         //merge if missing
        //         limits.putIfAbsent("memory", Quantity.fromString(memRequestResourceDefinition.getLimits()));
        //     }
        // }

        // //ephemeral storage: enforce limit when defined
        // if (ephemeralRequestResourceDefinition.getLimits() != null) {
        //     //merge if set
        //     limits.putIfAbsent(
        //         "ephemeral-storage",
        //         Quantity.fromString(ephemeralRequestResourceDefinition.getLimits())
        //     );
        // }

        // resources.setLimits(limits);

        return resources;
    }

    protected @Nullable Map<String, String> buildNodeSelector(T runnable) {
        Map<String, String> selectors = new HashMap<>();
        if (runnable.getNodeSelector() != null && !runnable.getNodeSelector().isEmpty()) {
            selectors.putAll(
                runnable
                    .getNodeSelector()
                    .stream()
                    .collect(Collectors.toMap(CoreNodeSelector::key, CoreNodeSelector::value))
            );
        }

        K8sRunnable template = Optional.ofNullable(getTemplate(runnable.getTemplate()))
            .map(K8sTemplate::getProfile)
            .orElse(null);

        if (template != null && template.getNodeSelector() != null && !template.getNodeSelector().isEmpty()) {
            selectors.putAll(
                template
                    .getNodeSelector()
                    .stream()
                    .collect(Collectors.toMap(CoreNodeSelector::key, CoreNodeSelector::value))
            );
        }
        if (selectors.isEmpty()) {
            return null;
        }

        return selectors;
    }

    protected @Nullable List<V1Toleration> buildTolerations(T runnable) {
        List<V1Toleration> tolerations = new ArrayList<>();

        if (runnable.getTolerations() != null && !runnable.getTolerations().isEmpty()) {
            tolerations.addAll(
                runnable
                    .getTolerations()
                    .stream()
                    .map(t -> t)
                    .collect(Collectors.toList())
            );
        }

        K8sRunnable template = Optional.ofNullable(getTemplate(runnable.getTemplate()))
            .map(K8sTemplate::getProfile)
            .orElse(null);

        if (template != null && template.getTolerations() != null && !template.getTolerations().isEmpty()) {
            tolerations.addAll(
                template
                    .getTolerations()
                    .stream()
                    .map(t -> t)
                    .collect(Collectors.toList())
            );
        }

        if (tolerations.isEmpty()) {
            return null;
        }

        return tolerations;
    }

    protected List<String> buildCommand(T runnable) {
        return Optional.ofNullable(runnable.getCommand()).map(Arrays::asList).orElse(null);
    }

    protected List<String> buildArgs(T runnable) {
        return Optional.ofNullable(runnable.getArgs()).map(Arrays::asList).orElse(null);
    }

    @Nullable
    protected List<V1LocalObjectReference> buildImagePullSecrets(T runnable) {
        //always include registry secret if defined
        return Optional.ofNullable(registrySecret)
            .map(s -> Collections.singletonList(new V1LocalObjectReference().name(registrySecret)))
            .orElse(null);
    }

    protected V1Secret buildRunSecret(T runnable) {
        Map<String, String> data = new HashMap<>();

        //add all user-defined secrets as-is
        if (runnable.getSecrets() != null) {
            runnable.getSecrets().forEach(s -> data.put(s.name(), s.value()));
        }

        //set core config as env
        if (runnable.getConfigurationMap() != null) {
            runnable
                .getConfigurationMap()
                .entrySet()
                .forEach(e -> data.put(e.getKey().toUpperCase(), e.getValue()));
        }

        //set core credentials as env
        if (runnable.getCredentialsMap() != null) {
            runnable
                .getCredentialsMap()
                .entrySet()
                .forEach(e -> data.put(e.getKey().toUpperCase(), e.getValue()));
        }

        if (!data.isEmpty()) {
            V1Secret secret = k8sSecretHelper.convertSecrets(k8sSecretHelper.getSecretName(runnable.getId()), data);

            if (secret != null && secret.getMetadata() != null) {
                //attach labels
                Map<String, String> labels = buildLabels(runnable);
                labels
                    .entrySet()
                    .forEach(e -> {
                        secret.getMetadata().putLabelsItem(e.getKey(), e.getValue());
                    });
            }

            return secret;
        }

        return null;
    }

    @SuppressWarnings("null")
    protected void storeRunSecret(V1Secret secret) throws K8sFrameworkException {
        try {
            k8sSecretHelper.storeSecretData(
                secret.getMetadata().getName(),
                secret.getStringData(),
                secret.getMetadata().getLabels()
            );
        } catch (JsonProcessingException e) {
            throw new K8sFrameworkException(e.getMessage());
        } catch (ApiException e) {
            throw new K8sFrameworkException(e.getMessage(), e.getResponseBody(), e.getCode());
        }
    }

    protected void cleanRunSecret(T runnable) {
        String secretName = k8sSecretHelper.getSecretName(runnable.getId());
        try {
            k8sSecretHelper.deleteSecret(secretName);
        } catch (ApiException e) {
            log.warn("Failed to delete secret {}", secretName, e);
        }
    }

    public V1ConfigMap buildInitConfigMap(T runnable) throws K8sFrameworkException {
        //check context refs and build config
        if (
            (runnable.getContextSources() == null || runnable.getContextSources().isEmpty()) &&
            (runnable.getContextRefs() == null || runnable.getContextRefs().isEmpty())
        ) {
            //nothing to do
            return null;
        }

        //build and create configMap
        log.debug("build initConfigMap for {}", runnable.getId());
        if (log.isTraceEnabled()) {
            log.trace("contextSources {}", runnable.getContextSources());
            log.trace("contextRefs {}", runnable.getContextRefs());
        }

        try {
            // Generate Config map
            Optional<List<ContextRef>> contextRefsOpt = Optional.ofNullable(runnable.getContextRefs());
            Optional<List<ContextSource>> contextSourcesOpt = Optional.ofNullable(runnable.getContextSources());

            Map<String, String> data = MapUtils.mergeMultipleMaps(
                // Generate context-refs.txt if exist
                contextRefsOpt
                    .map(contextRefsList ->
                        Map.of(
                            "context-refs.txt",
                            contextRefsList
                                .stream()
                                .map(v -> v.toCsv())
                                .collect(Collectors.joining("\n"))
                        )
                    )
                    .orElseGet(Map::of),
                // Generate context-sources.txt if exist
                contextSourcesOpt
                    .map(contextSources ->
                        contextSources
                            .stream()
                            .filter(e -> StringUtils.hasText(e.getBase64()))
                            .collect(
                                Collectors.toMap(
                                    c -> Base64.getUrlEncoder().withoutPadding().encodeToString(c.getName().getBytes()),
                                    c -> new String(Base64.getDecoder().decode(c.getBase64()), StandardCharsets.UTF_8)
                                )
                            )
                    )
                    .orElseGet(Map::of),
                contextSourcesOpt
                    .map(contextSources ->
                        Map.of(
                            "context-sources-map.txt",
                            contextSources
                                .stream()
                                .filter(e -> StringUtils.hasText(e.getBase64()))
                                .map(
                                    c ->
                                        Base64.getUrlEncoder().withoutPadding().encodeToString(c.getName().getBytes()) +
                                        "," +
                                        c.getName() +
                                        "\n"
                                )
                                .collect(Collectors.joining(""))
                        )
                    )
                    .orElseGet(Map::of)
            );

            V1ConfigMap configMap = buildInitConfigMap(runnable, data);
            if (log.isTraceEnabled()) {
                log.trace("configMap for {}: {}", runnable.getId(), configMap);
            }

            return configMap;
        } catch (NullPointerException e) {
            throw new K8sFrameworkException(e.getMessage());
        }
    }

    public V1ConfigMap buildInitConfigMap(T runnable, Map<String, String> contextData) throws K8sFrameworkException {
        //build and create configMap
        log.debug("build initConfigMap for {}", runnable.getId());
        if (log.isTraceEnabled()) {
            log.trace("contextData {}", contextData);
        }

        try {
            V1ConfigMap configMap = new V1ConfigMap()
                .metadata(
                    new V1ObjectMeta().name(initConfigName + "-" + runnable.getId()).labels(buildLabels(runnable))
                )
                .data(contextData != null ? contextData : Map.of());

            if (log.isTraceEnabled()) {
                log.trace("configMap for {}: {}", runnable.getId(), configMap);
            }

            return configMap;
        } catch (NullPointerException e) {
            throw new K8sFrameworkException(e.getMessage());
        }
    }

    public V1SecurityContext buildSecurityContext(T runnable) throws K8sFrameworkException {
        V1SecurityContext context = new V1SecurityContext();
        //always disable privileged
        context.privileged(false);

        //enforce policy for non root when requested by admin
        if (disableRoot) {
            context.capabilities(new V1Capabilities().drop(Collections.singletonList("ALL")));
            context.allowPrivilegeEscalation(false);
            context.runAsNonRoot(true);
        }

        if (seccompProfile != null) {
            //set seccomp profile
            context.setSeccompProfile(new V1SeccompProfile().type(seccompProfile));
        }

        //check for additional config, root is *always* disallowed
        if (runnable.getRunAsUser() != null && runnable.getRunAsUser() != 0) {
            context.setRunAsUser((long) runnable.getRunAsUser().intValue());
        }
        if (runnable.getRunAsGroup() != null && runnable.getRunAsGroup() != 0) {
            context.setRunAsGroup((long) runnable.getRunAsGroup().intValue());
        }

        return context;
    }

    public V1PodSecurityContext buildPodSecurityContext(T runnable) throws K8sFrameworkException {
        V1PodSecurityContext context = new V1PodSecurityContext();

        //enforce policy for non root when requested by admin
        if (disableRoot) {
            context.runAsNonRoot(true);
        }

        if (seccompProfile != null) {
            //set seccomp profile
            context.setSeccompProfile(new V1SeccompProfile().type(seccompProfile));
        }

        //check for additional config, root is *always* disallowed
        if (runnable.getRunAsUser() != null && runnable.getRunAsUser() != 0) {
            context.setRunAsUser((long) runnable.getRunAsUser().intValue());
        }
        if (runnable.getRunAsGroup() != null && runnable.getRunAsGroup() != 0) {
            context.setRunAsGroup((long) runnable.getRunAsGroup().intValue());
        }
        if (runnable.getFsGroup() != null && runnable.getFsGroup() != 0) {
            context.setFsGroup((long) runnable.getFsGroup().intValue());
        }
        return context;
    }

    public String buildPriorityClassName(T runnable) throws K8sFrameworkException {
        K8sRunnable template = Optional.ofNullable(getTemplate(runnable.getTemplate()))
            .map(K8sTemplate::getProfile)
            .orElse(null);

        if (template != null) {
            return template.getPriorityClass();
        }

        return runnable.getPriorityClass();
    }

    public String buildRuntimeClassName(T runnable) throws K8sFrameworkException {
        K8sRunnable template = Optional.ofNullable(getTemplate(runnable.getTemplate()))
            .map(K8sTemplate::getProfile)
            .orElse(null);

        if (template != null) {
            return template.getRuntimeClass();
        }

        return runnable.getRuntimeClass();
    }

    public V1Affinity buildAffinity(T runnable) throws K8sFrameworkException {
        K8sRunnable template = Optional.ofNullable(getTemplate(runnable.getTemplate()))
            .map(K8sTemplate::getProfile)
            .orElse(null);

        if (template != null) {
            return template.getAffinity();
        }

        return runnable.getAffinity();
    }

    public List<V1PersistentVolumeClaim> buildPersistentVolumeClaims(T runnable) throws K8sFrameworkException {
        // Volumes to attach to the pod based on the volume spec with the additional volume_type
        List<V1PersistentVolumeClaim> volumes = new LinkedList<>();
        if (runnable.getVolumes() != null) {
            runnable
                .getVolumes()
                .stream()
                // PVC or worklfow volumes should be prepared for creation
                .filter(
                    v ->
                        CoreVolume.VolumeType.persistent_volume_claim.equals(v.getVolumeType()) ||
                        CoreVolume.VolumeType.workflow_volume.equals(v.getVolumeType())
                )
                .forEach(v -> {
                    //build claim
                    Map<String, String> spec = Optional.ofNullable(v.getSpec()).orElse(Collections.emptyMap());
                    Quantity quantity = Quantity.fromString(
                        spec.getOrDefault("size", pvcRequestResourceDefinition.getValue())
                    );
                    V1VolumeResourceRequirements req = new V1VolumeResourceRequirements().requests(
                        Map.of("storage", quantity)
                    );

                    //enforce limit
                    //TODO check if valid!
                    if (pvcLimitResourceDefinition.getValue() != null) {
                        Quantity limit = Quantity.fromString(pvcLimitResourceDefinition.getValue());
                        req.setLimits(Map.of("storage", limit));
                    }

                    boolean isWf = CoreVolume.VolumeType.workflow_volume.equals(v.getVolumeType());
                    String name = isWf
                        ? spec.getOrDefault("claimName", v.getName())
                        : k8sBuilderHelper.getVolumeName(runnable.getId(), v.getName());

                    V1PersistentVolumeClaim claim = new V1PersistentVolumeClaim()
                        .metadata(new V1ObjectMeta().name(name).labels(buildLabels(runnable)))
                        .spec(
                            new V1PersistentVolumeClaimSpec()
                                .accessModes(Collections.singletonList(isWf ? workflowPvcAccessMode : "ReadWriteOnce"))
                                .volumeMode("Filesystem")
                                .storageClassName(
                                    spec.getOrDefault("storage_class", isWf ? workflowPvcStorageClass : pvcStorageClass)
                                )
                                .resources(req)
                        );

                    volumes.add(claim);
                });
        }

        //volumes defined in template
        //TODO evaluate support
        K8sRunnable template = Optional.ofNullable(getTemplate(runnable.getTemplate()))
            .map(K8sTemplate::getProfile)
            .orElse(null);

        if (template != null && template.getVolumes() != null) {
            template
                .getVolumes()
                .stream()
                .filter(v -> v.getVolumeType() == CoreVolume.VolumeType.persistent_volume_claim)
                .forEach(v -> {
                    //TODO evaluate support
                    log.warn("Volumes defined in templates are not fully supported");
                });
        }

        return volumes;
    }

    public List<V1PersistentVolumeClaim> buildSharedVolumeClaims(T runnable) throws K8sFrameworkException {
        // Volumes to attach to the pod based on the volume spec with the additional volume_type
        List<V1PersistentVolumeClaim> volumes = new LinkedList<>();
        if (runnable.getVolumes() != null) {
            runnable
                .getVolumes()
                .stream()
                .filter(v -> v.getVolumeType() == CoreVolume.VolumeType.shared_volume)
                .forEach(v -> {
                    //build claim
                    Map<String, String> spec = Optional.ofNullable(v.getSpec()).orElse(Collections.emptyMap());
                    String name = spec.getOrDefault("claimName", v.getName());

                    //static build definition
                    V1PersistentVolumeClaim claim = new V1PersistentVolumeClaim()
                        .metadata(new V1ObjectMeta().name(name).labels(buildLabels(runnable)))
                        .spec(new V1PersistentVolumeClaimSpec().volumeMode("Filesystem"));

                    volumes.add(claim);
                });
        }

        //volumes defined in template
        //TODO evaluate support
        // K8sRunnable template = null;

        return volumes;
    }
}
