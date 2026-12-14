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

package it.smartcommunitylabdhub.runtime.kubeai.config;

import it.smartcommunitylabdhub.commons.annotations.common.LifecycleManagerType;
import it.smartcommunitylabdhub.commons.config.YamlPropertySourceFactory;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sCRRunnable;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.kubeai.base.KubeAIServeRunStatus;
import it.smartcommunitylabdhub.runtime.kubeai.stt.KubeAISpeechToTextRuntime;
import it.smartcommunitylabdhub.runtime.kubeai.stt.specs.KubeAISpeechToTextRunSpec;
import it.smartcommunitylabdhub.runtime.kubeai.text.KubeAITextRuntime;
import it.smartcommunitylabdhub.runtime.kubeai.text.specs.KubeAITextRunSpec;
import it.smartcommunitylabdhub.runtimes.lifecycle.RunLifecycleManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

@Configuration
@PropertySource(value = "classpath:/runtime-kubeai.yml", factory = YamlPropertySourceFactory.class)
public class KubeAIConfig {

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = KubeAISpeechToTextRunSpec.KIND)
    RunLifecycleManager<KubeAISpeechToTextRunSpec, KubeAIServeRunStatus, K8sCRRunnable> kubeAISpeechToTextRunLifecycleManager(KubeAISpeechToTextRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = KubeAITextRunSpec.KIND)
    RunLifecycleManager<KubeAITextRunSpec, KubeAIServeRunStatus, K8sCRRunnable> kubeAITextRunLifecycleManager(KubeAITextRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }
}
