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

package it.smartcommunitylabdhub.runtime.flower.config;

import it.smartcommunitylabdhub.commons.annotations.common.LifecycleManagerType;
import it.smartcommunitylabdhub.commons.config.YamlPropertySourceFactory;
import it.smartcommunitylabdhub.framework.k8s.runnables.K8sRunnable;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runtime.flower.app.FlowerAppRuntime;
import it.smartcommunitylabdhub.runtime.flower.app.specs.FlowerAppRunSpec;
import it.smartcommunitylabdhub.runtime.flower.specs.FlowerRunStatus;
import it.smartcommunitylabdhub.runtimes.lifecycle.RunLifecycleManager;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

@Configuration
@PropertySource(value = "classpath:/runtime-flower.yml", factory = YamlPropertySourceFactory.class)
public class FlowerConfig {

    @Bean(name = "flowerImages")
    @ConfigurationProperties(prefix = "runtime.flower.images")
    public Map<String, String> pythonImages() {
        return new HashMap<>();
    }

    @Bean
    @LifecycleManagerType(type = Run.class, kinds = FlowerAppRunSpec.KIND)
    RunLifecycleManager<FlowerAppRunSpec, FlowerRunStatus, K8sRunnable> flowerAppRunLifecycleManager(FlowerAppRuntime runtime) {
        return new RunLifecycleManager<>(runtime);
    }
}
