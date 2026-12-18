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

package it.smartcommunitylabdhub.runtime.sklearn;

import com.fasterxml.jackson.core.type.TypeReference;
import it.smartcommunitylabdhub.commons.Keys;
import it.smartcommunitylabdhub.commons.accessors.fields.KeyAccessor;
import it.smartcommunitylabdhub.commons.accessors.spec.TaskSpecAccessor;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.jackson.JacksonMapper;
import it.smartcommunitylabdhub.commons.models.enums.State;
import it.smartcommunitylabdhub.commons.utils.EntityUtils;
import it.smartcommunitylabdhub.files.models.FileInfo;
import it.smartcommunitylabdhub.framework.k8s.kubernetes.K8sBuilderHelper;
import it.smartcommunitylabdhub.framework.k8s.kubernetes.K8sLabelHelper;
import it.smartcommunitylabdhub.framework.k8s.model.ContextRef;
import it.smartcommunitylabdhub.framework.k8s.model.ContextSource;
import it.smartcommunitylabdhub.framework.k8s.objects.AppProtocol;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreEnv;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreLabel;
import it.smartcommunitylabdhub.framework.k8s.objects.CorePort;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreResource;
import it.smartcommunitylabdhub.framework.k8s.objects.CoreVolume;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnable;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sServeRunnable;
import it.smartcommunitylabdhub.functions.Function;
import it.smartcommunitylabdhub.functions.FunctionManager;
import it.smartcommunitylabdhub.models.Model;
import it.smartcommunitylabdhub.models.ModelManager;
import it.smartcommunitylabdhub.relationships.RelationshipDetail;
import it.smartcommunitylabdhub.relationships.RelationshipName;
import it.smartcommunitylabdhub.relationships.RelationshipsMetadata;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.mlflow.models.MLServerSettingsParameters;
import it.smartcommunitylabdhub.runtime.mlflow.models.MLServerSettingsSpec;
import it.smartcommunitylabdhub.runtime.modelserve.specs.ModelServeServeTaskSpec;
import it.smartcommunitylabdhub.runtime.sklearn.specs.SKLearnModelSpec;
import it.smartcommunitylabdhub.runtime.sklearn.specs.SklearnServeFunctionSpec;
import it.smartcommunitylabdhub.runtime.sklearn.specs.SklearnServeRunSpec;
import it.smartcommunitylabdhub.runtime.sklearn.specs.SklearnServeTaskSpec;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

@Slf4j
public class SklearnServeRunner {

    public static final int HTTP_PORT = 8080;
    public static final int GRPC_PORT = 8081;
    public static final int UID = 1000;
    public static final int GID = 1000;

    private final String image;
    private final int userId;
    private final int groupId;
    private final String volumeSizeSpec;
    private final SklearnServeFunctionSpec functionSpec;
    private final Map<String, String> secretData;

    private final K8sBuilderHelper k8sBuilderHelper;
    private final K8sLabelHelper k8sLabelHelper;

    private final ModelManager modelService;
    private final FunctionManager functionService;

    public SklearnServeRunner(
        String image,
        Integer userId,
        Integer groupId,
        String volumeSizeSpec,
        SklearnServeFunctionSpec functionSpec,
        Map<String, String> secretData,
        K8sBuilderHelper k8sBuilderHelper,
        K8sLabelHelper k8sLabelHelper,
        ModelManager modelService,
        FunctionManager functionService
    ) {
        this.image = image;
        this.functionSpec = functionSpec;
        this.secretData = secretData;
        this.k8sBuilderHelper = k8sBuilderHelper;
        this.k8sLabelHelper = k8sLabelHelper;
        this.modelService = modelService;
        this.functionService = functionService;

        this.volumeSizeSpec = volumeSizeSpec;
        this.userId = userId != null ? userId : UID;
        this.groupId = groupId != null ? groupId : GID;
    }

    public K8sRunnable produce(Run run) {
        SklearnServeRunSpec runSpec = SklearnServeRunSpec.with(run.getSpec());
        ModelServeServeTaskSpec taskSpec = runSpec.getTaskServeSpec();
        TaskSpecAccessor taskAccessor = TaskSpecAccessor.with(taskSpec.toMap());

        List<CoreEnv> coreEnvList = new ArrayList<>(
            List.of(new CoreEnv("PROJECT_NAME", run.getProject()), new CoreEnv("RUN_ID", run.getId()))
        );

        List<CoreEnv> coreSecrets =
            secretData == null
                ? null
                : secretData
                      .entrySet()
                      .stream()
                      .map(e -> new CoreEnv(e.getKey(), e.getValue()))
                      .toList();

        Optional.ofNullable(taskSpec.getEnvs()).ifPresent(coreEnvList::addAll);

        List<CoreVolume> coreVolumes = new ArrayList<>(
            taskSpec.getVolumes() != null ? taskSpec.getVolumes() : List.of()
        );

        //check if scratch disk is requested as resource or set default
        String volumeSize =
            taskSpec.getResources() != null && taskSpec.getResources().getDisk() != null
                ? taskSpec.getResources().getDisk()
                : volumeSizeSpec;
        CoreResource diskResource = new CoreResource();
        diskResource.setDisk(volumeSize);

        Optional.ofNullable(k8sBuilderHelper).ifPresent(helper -> {
            Optional.ofNullable(helper.buildSharedVolume(diskResource)).ifPresent(coreVolumes::add);
        });

        //path is in run spec after build
        String path = runSpec.getPath();
        if (!StringUtils.hasText(path)) {
            throw new IllegalArgumentException("model path is missing or invalid");
        }

        // special case: path as entity key - reference to a model
        if (path.startsWith(Keys.STORE_PREFIX)) {
            KeyAccessor keyAccessor = KeyAccessor.with(path);
            if (!EntityUtils.getEntityName(Model.class).equalsIgnoreCase(keyAccessor.getType())) {
                throw new CoreRuntimeException("invalid entity kind reference, expected model");
            }
            try {
                Model model =
                    keyAccessor.getId() != null
                        ? modelService.get(keyAccessor.getId())
                        : modelService.getLatestByKey(keyAccessor.getProject(), path);
                if (model == null) {
                    throw new CoreRuntimeException("invalid entity reference, sklearn model not found");
                }
                if (!model.getKind().equals("sklearn")) {
                    throw new CoreRuntimeException("invalid entity reference, expected sklearn model");
                }
                RelationshipDetail rel = new RelationshipDetail();
                rel.setType(RelationshipName.CONSUMES);
                rel.setSource(run.getKey());
                rel.setDest(model.getKey());
                RelationshipsMetadata relationships = RelationshipsMetadata.from(run.getMetadata());
                relationships.getRelationships().add(rel);
                run.getMetadata().putAll(relationships.toMap());

                path = getFilePath(model);
            } catch (NoSuchElementException | NoSuchEntityException | StoreException e) {
                throw new CoreRuntimeException("invalid entity reference, sklearn model not found", e);
            }
        }

        //read source and build context
        UriComponents uri = UriComponentsBuilder.fromUriString(path).build();

        //let's make sure we have a valid model uri
        if (uri.getScheme() == null || !StringUtils.hasText(uri.getScheme())) {
            throw new IllegalArgumentException("invalid model url, missing scheme");
        }
        if (uri.getHost() == null || !StringUtils.hasText(uri.getHost())) {
            throw new IllegalArgumentException("invalid model url");
        }
        if (uri.getPathSegments() == null || uri.getPathSegments().isEmpty()) {
            throw new IllegalArgumentException("invalid model url");
        }

        String fileName = uri.getPathSegments().getLast();
        String mlName = StringUtils.hasText(functionSpec.getModelName()) ? functionSpec.getModelName() : "model";

        //read source and build context
        List<ContextRef> contextRefs = Collections.singletonList(
            ContextRef.builder().source(path).protocol(uri.getScheme()).destination(mlName + "/" + fileName).build()
        );

        List<ContextSource> contextSources = new ArrayList<>();

        MLServerSettingsSpec mlServerSettingsSpec = MLServerSettingsSpec.builder()
            .name(mlName)
            .implementation("mlserver_sklearn.SKLearnModel")
            // .platform()
            .parameters(
                MLServerSettingsParameters.builder()
                    .uri("./" + mlName + "/" + fileName)
                    // .contentType()
                    .build()
            )
            .build();

        //write model settings
        try {
            ContextSource entry = ContextSource.builder()
                .name("model-settings.json")
                .base64(
                    Base64.getEncoder().encodeToString(
                        JacksonMapper.CUSTOM_OBJECT_MAPPER.writeValueAsString(mlServerSettingsSpec).getBytes()
                    )
                )
                .build();
            contextSources.add(entry);
        } catch (IOException ioe) {
            throw new CoreRuntimeException("error with reading entrypoint for runtime-sklearn", ioe);
        }

        List<String> args = new ArrayList<>(List.of("start", "/shared/"));

        CorePort servicePort = new CorePort(HTTP_PORT, HTTP_PORT, AppProtocol.openinference_v2);
        CorePort grpcPort = new CorePort(GRPC_PORT, GRPC_PORT, AppProtocol.openinference_v2);

        //evaluate service names
        List<String> serviceNames = new ArrayList<>();
        if (taskSpec.getServiceName() != null && StringUtils.hasText(taskSpec.getServiceName())) {
            //prepend with function name
            serviceNames.add(taskAccessor.getFunction() + "-" + taskSpec.getServiceName());
        }

        if (functionService != null) {
            try {
                //check if latest
                Function latest = functionService.getLatestByName(run.getProject(), taskAccessor.getFunction());
                if (taskAccessor.getFunctionId().equals(latest.getId())) {
                    //prepend with function name
                    serviceNames.add(taskAccessor.getFunction() + "-latest");
                }
            } catch (StoreException | NoSuchEntityException e) {
                log.warn("skip '-latest' alias for {}: {}", taskAccessor.getFunction(), e.getMessage());
            }
        }

        String img = StringUtils.hasText(functionSpec.getImage()) ? functionSpec.getImage() : image;

        //validate image
        if (img == null || !img.startsWith(SklearnServeRuntime.IMAGE)) {
            throw new IllegalArgumentException("invalid or empty image, must be based on " + SklearnServeRuntime.IMAGE);
        }

        //build runnable
        K8sRunnable k8sServeRunnable = K8sServeRunnable.builder()
            .runtime(SklearnServeRuntime.RUNTIME)
            .task(SklearnServeTaskSpec.KIND)
            .state(State.READY.name())
            .labels(
                k8sLabelHelper != null
                    ? List.of(new CoreLabel(k8sLabelHelper.buildCoreLabel("function"), taskAccessor.getFunction()))
                    : null
            )
            //base
            .image(img)
            .command("mlserver")
            .args(args.toArray(new String[0]))
            .contextSources(contextSources)
            .contextRefs(contextRefs)
            .envs(coreEnvList)
            .secrets(coreSecrets)
            .resources(k8sBuilderHelper != null ? k8sBuilderHelper.convertResources(taskSpec.getResources()) : null)
            .volumes(coreVolumes)
            .template(taskSpec.getProfile())
            //specific
            .replicas(taskSpec.getReplicas())
            .servicePorts(List.of(servicePort, grpcPort))
            .serviceType(taskSpec.getServiceType())
            .serviceNames(serviceNames != null && !serviceNames.isEmpty() ? serviceNames : null)
            //fixed securityContext
            .fsGroup(groupId)
            .runAsGroup(groupId)
            .runAsUser(userId)
            .build();

        k8sServeRunnable.setId(run.getId());
        k8sServeRunnable.setProject(run.getProject());

        return k8sServeRunnable;
    }

    /**
     * Retrieves the path of the model file (either .pkl or .joblib) inside the model.
     *
     * @param model the model
     * @return the path of the model file
     * @throws CoreRuntimeException if the model files are not present or the model file is not found
     */
    private String getFilePath(Model model) {
        SKLearnModelSpec spec = new SKLearnModelSpec();
        spec.configure(model.getSpec());

        String path = spec.getPath();

        if (!StringUtils.hasText(path)) {
            throw new IllegalArgumentException("model path is missing or invalid");
        }

        if (!path.endsWith("/")) {
            //use as-is
            return path;
        }

        //lookup for a compatible model in folder
        TypeReference<List<FileInfo>> typeRef = new TypeReference<List<FileInfo>>() {};
        List<FileInfo> files = JacksonMapper.CUSTOM_OBJECT_MAPPER.convertValue(model.getStatus().get("files"), typeRef);
        if (files == null || files.isEmpty()) {
            throw new IllegalArgumentException("model files not found");
        }

        FileInfo modelFile = files
            .stream()
            .filter(f -> f.getName().matches(".*\\.pkl$|.*\\.joblib$"))
            .findFirst()
            .orElse(null);
        if (modelFile == null) {
            throw new IllegalArgumentException("model file not found");
        }

        return path + modelFile.getPath();
    }
}
