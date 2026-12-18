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

package it.smartcommunitylabdhub.runtime.vllm.base;

import it.smartcommunitylabdhub.authorization.services.CredentialsService;
import it.smartcommunitylabdhub.commons.accessors.fields.KeyAccessor;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.services.ConfigurationService;
import it.smartcommunitylabdhub.commons.services.SecretService;
import it.smartcommunitylabdhub.framework.k8s.base.K8sFunctionBaseRuntime;
import it.smartcommunitylabdhub.framework.k8s.model.K8sServiceDetails;
import it.smartcommunitylabdhub.framework.k8s.model.K8sServiceInfo;
import it.smartcommunitylabdhub.framework.k8s.objects.AppProtocol;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreResource;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnable;
import it.smartcommunitylabdhub.functions.FunctionManager;
import it.smartcommunitylabdhub.models.ModelManager;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.lifecycle.RunState;
import it.smartcommunitylabdhub.runtime.modelserve.models.LoRAAdapter;
import it.smartcommunitylabdhub.runtime.modelserve.models.OpenAIService;
import it.smartcommunitylabdhub.runtime.vllm.base.specs.VLLMServeFunctionSpec;
import it.smartcommunitylabdhub.runtime.vllm.base.specs.VLLMServeRunSpec;
import it.smartcommunitylabdhub.runtime.vllm.base.specs.VLLMServeRunStatus;
import it.smartcommunitylabdhub.runtime.vllm.base.specs.VLLMServeTaskSpec;
import it.smartcommunitylabdhub.runtime.vllm.config.VLLMProperties;
import it.smartcommunitylabdhub.runtime.vllm.text.specs.VLLMServeTextFunctionSpec;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

@Slf4j
public abstract class VLLMServeRuntime<F extends VLLMServeFunctionSpec, R extends VLLMServeRunSpec>
    extends K8sFunctionBaseRuntime<F, R, VLLMServeRunStatus, K8sRunnable>
    implements InitializingBean
{

    public static final String IMAGE = "vllm/vllm-openai";
    public static final String CPU_SUFFIX = "-cpu";

    protected static final String VLLM_ENGINE = "VLLM";

    @Autowired
    protected SecretService secretService;

    @Autowired
    protected ModelManager modelService;

    @Autowired
    protected FunctionManager functionService;

    @Autowired
    protected CredentialsService credentialsService;

    @Autowired
    protected ConfigurationService configurationService;

    @Autowired
    protected VLLMProperties properties;

    public abstract Map<String, String> getOpenAIFeatures();

    /**
     * Resolve the name vLLM serves the model under, once at build: the given model_name, otherwise the name
     * of the model referenced by the url (as the runner names it). Runner and status read it from the run spec.
     */
    protected String resolveModelName(String modelName, String url) {
        if (StringUtils.hasText(modelName)) {
            return modelName;
        }

        String name = KeyAccessor.with(url).getName();
        return StringUtils.hasText(name) ? name : null;
    }

    public abstract Map<String, String> getExtraFeatures();

    @Override
    public VLLMServeRunStatus onRunning(@NotNull Run run, RunRunnable runnable) {
        VLLMServeRunStatus status = VLLMServeRunStatus.with(run.getStatus());
        VLLMServeTextFunctionSpec functionSpec = VLLMServeTextFunctionSpec.with(run.getSpec());
        VLLMServeRunSpec runSpec = VLLMServeRunSpec.with(run.getSpec());

        if (status == null || functionSpec == null) {
            return null;
        }

        if (status.getService() != null && status.getService().getUrl() != null && status.getOpenai() == null) {
            K8sServiceInfo service = status.getService();
            String baseUrl = service.getUrl();

            Set<K8sServiceDetails> urls = new HashSet<>();
            if (service.getUrls() != null) {
                urls.addAll(service.getUrls());
            }

            // Add v1 url as generic service
            urls.add(new K8sServiceDetails(baseUrl + "/v1", VLLMServeRunner.HTTP_PORT, AppProtocol.openai.name()));

            service.setUrls(new ArrayList<>(urls));
            status.setService(service);

            OpenAIService openai = new OpenAIService();
            openai.setBaseUrl(baseUrl + "/v1");
            openai.setModel(runSpec.getModelName());
            openai.setModelUrl(StringUtils.hasText(runSpec.getUrl()) ? runSpec.getUrl() : functionSpec.getUrl());

            if (functionSpec.getAdapters() != null) {
                openai.setAdapters(
                    functionSpec
                        .getAdapters()
                        .stream()
                        .map(a -> LoRAAdapter.builder().name(a.getName()).build())
                        .toList()
                );
            }

            //set features and persist
            openai.setEngine(VLLM_ENGINE);
            openai.setFeatures(new LinkedList<>(getOpenAIFeatures().keySet()));
            status.setOpenai(openai);
        }

        status.setState(RunState.RUNNING.name());
        status.setMessage("Model %s ready".formatted(runSpec.getModelName()));
        return status;
    }

    /**
     * Image for the run: the function image when set (as-is, always), otherwise the configured image
     * when the run requests a GPU, or its CPU variant (same repository with the cpu suffix, same tag)
     */
    protected String resolveImage(@NotNull Run run, VLLMServeFunctionSpec functionSpec) {
        if (functionSpec != null && StringUtils.hasText(functionSpec.getImage())) {
            return functionSpec.getImage();
        }

        CoreResource resources = VLLMServeTaskSpec.with(run.getSpec()).getResources();
        return VLLMServeRunner.isGpuRequested(resources) ? properties.getImage() : cpuImage(properties.getImage());
    }

    /**
     * Derive the CPU image from a GPU image: <repository>-cpu[:tag]
     */
    public static String cpuImage(String image) {
        if (!StringUtils.hasText(image)) {
            return image;
        }

        //tag or digest follow the last path segment
        int start = image.lastIndexOf('/') + 1;
        int end = image.length();
        int tag = image.indexOf(':', start);
        int digest = image.indexOf('@', start);
        if (tag > 0) {
            end = tag;
        }
        if (digest > 0 && digest < end) {
            end = digest;
        }

        String repository = image.substring(0, end);
        if (repository.endsWith(CPU_SUFFIX)) {
            return image;
        }

        return repository + CPU_SUFFIX + image.substring(end);
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        Assert.hasText(properties.getImage(), "image can not be null or empty");
        // Assert.isTrue(image.startsWith(IMAGE), "image must be a version of " + IMAGE);
    }
}
