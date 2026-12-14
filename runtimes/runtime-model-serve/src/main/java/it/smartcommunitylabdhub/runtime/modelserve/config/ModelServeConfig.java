/**
 * Copyright 2025 the original author or authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package it.smartcommunitylabdhub.runtime.modelserve.config;

import it.smartcommunitylabdhub.commons.annotations.common.LifecycleManagerType;
import it.smartcommunitylabdhub.commons.config.YamlPropertySourceFactory;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnable;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.mlflow.MlflowServeRuntime;
import it.smartcommunitylabdhub.runtime.mlflow.specs.MlflowBuildRunSpec;
import it.smartcommunitylabdhub.runtime.mlflow.specs.MlflowRunSpec;
import it.smartcommunitylabdhub.runtime.mlflow.specs.MlflowServeRunSpec;
import it.smartcommunitylabdhub.runtime.modelserve.specs.ModelServeRunStatus;
import it.smartcommunitylabdhub.runtime.ollama.config.OllamaProperties;
import it.smartcommunitylabdhub.runtime.sglang.SGLangServeRuntime;
import it.smartcommunitylabdhub.runtime.sglang.config.SGLangProperties;
import it.smartcommunitylabdhub.runtime.sglang.specs.SGLangServeRunSpec;
import it.smartcommunitylabdhub.runtime.sklearn.SklearnServeRuntime;
import it.smartcommunitylabdhub.runtime.sklearn.specs.SklearnServeRunSpec;
import it.smartcommunitylabdhub.runtime.tei.TEIServeRuntime;
import it.smartcommunitylabdhub.runtime.tei.config.TEIProperties;
import it.smartcommunitylabdhub.runtime.tei.specs.TEIServeRunSpec;
import it.smartcommunitylabdhub.runtime.vllm.base.specs.VLLMServeRunStatus;
import it.smartcommunitylabdhub.runtime.vllm.config.VLLMProperties;
import it.smartcommunitylabdhub.runtime.vllm.pooling.VLLMServePoolingRuntime;
import it.smartcommunitylabdhub.runtime.vllm.pooling.specs.VLLMServePoolingRunSpec;
import it.smartcommunitylabdhub.runtime.vllm.speech.VLLMServeSpeechRuntime;
import it.smartcommunitylabdhub.runtime.vllm.speech.specs.VLLMServeSpeechRunSpec;
import it.smartcommunitylabdhub.runtime.vllm.text.VLLMServeTextRuntime;
import it.smartcommunitylabdhub.runtime.vllm.text.specs.VLLMServeTextRunSpec;
import it.smartcommunitylabdhub.runtimes.lifecycle.RunLifecycleManager;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

@Configuration
@PropertySource(value = "classpath:/runtime-modelserve.yml", factory = YamlPropertySourceFactory.class)
@EnableConfigurationProperties(
    { VLLMProperties.class, OllamaProperties.class, SGLangProperties.class, TEIProperties.class }
)
public class ModelServeConfig {

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = MlflowBuildRunSpec.KIND)
    RunLifecycleManager<MlflowRunSpec, ModelServeRunStatus, K8sRunnable> mlflowBuildRunLifecycleManager(MlflowServeRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = MlflowServeRunSpec.KIND)
    RunLifecycleManager<MlflowRunSpec, ModelServeRunStatus, K8sRunnable> mlflowServeRunLifecycleManager(MlflowServeRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = SGLangServeRunSpec.KIND)
    RunLifecycleManager<SGLangServeRunSpec, ModelServeRunStatus, K8sRunnable> sglangServeRunLifecycleManager(SGLangServeRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = SklearnServeRunSpec.KIND)
    RunLifecycleManager<SklearnServeRunSpec, ModelServeRunStatus, K8sRunnable> sklearnServeRunLifecycleManager(SklearnServeRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = TEIServeRunSpec.KIND)
    RunLifecycleManager<TEIServeRunSpec, ModelServeRunStatus, K8sRunnable> teiServeRunLifecycleManager(TEIServeRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = VLLMServeTextRunSpec.KIND)
    RunLifecycleManager<VLLMServeTextRunSpec, VLLMServeRunStatus, K8sRunnable> vllmServeTextRunLifecycleManager(VLLMServeTextRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = VLLMServeSpeechRunSpec.KIND)
    RunLifecycleManager<VLLMServeSpeechRunSpec, VLLMServeRunStatus, K8sRunnable> vllmServeSpeechRunLifecycleManager(VLLMServeSpeechRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = VLLMServePoolingRunSpec.KIND)
    RunLifecycleManager<VLLMServePoolingRunSpec, VLLMServeRunStatus, K8sRunnable> vllmServePoolingRunLifecycleManager(VLLMServePoolingRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }
}
