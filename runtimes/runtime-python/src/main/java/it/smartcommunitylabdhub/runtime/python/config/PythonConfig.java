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

package it.smartcommunitylabdhub.runtime.python.config;

import it.smartcommunitylabdhub.commons.annotations.common.LifecycleManagerType;
import it.smartcommunitylabdhub.commons.config.YamlPropertySourceFactory;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnable;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.python.hydra.HydraRuntime;
import it.smartcommunitylabdhub.runtime.python.hydra.specs.HydraRunSpec;
import it.smartcommunitylabdhub.runtime.python.hydra.specs.HydraRunStatus;
import it.smartcommunitylabdhub.runtime.python.hydra.specs.HydraSubtaskRunSpec;
import it.smartcommunitylabdhub.runtimes.lifecycle.RunLifecycleManager;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.PropertySource;

@Configuration
@PropertySource(value = "classpath:/runtime-python.yml", factory = YamlPropertySourceFactory.class)
public class PythonConfig {

    @Bean("pythonProperties")
    @Primary
    @ConfigurationProperties(prefix = "runtime.python", ignoreUnknownFields = true)
    public PythonProperties pythonProperties() {
        return new PythonProperties();
    }

    @Bean("guardrailProperties")
    @ConfigurationProperties(prefix = "runtime.guardrail", ignoreUnknownFields = true)
    public PythonProperties guardrailProperties() {
        return new PythonProperties();
    }

    @Bean("openinferenceProperties")
    @ConfigurationProperties(prefix = "runtime.openinference", ignoreUnknownFields = true)
    public PythonProperties openinferenceProperties() {
        return new PythonProperties();
    }

    @Bean("hydraProperties")
    @ConfigurationProperties(prefix = "runtime.hydra", ignoreUnknownFields = true)
    public PythonProperties hydraProperties() {
        return new PythonProperties();
    }

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = HydraSubtaskRunSpec.KIND)
    RunLifecycleManager<HydraRunSpec, HydraRunStatus, K8sRunnable> hydraSubtaskRunLifecycleManager(HydraRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }
}
