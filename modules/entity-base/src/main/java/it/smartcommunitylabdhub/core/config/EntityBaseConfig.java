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

package it.smartcommunitylabdhub.core.config;

import it.smartcommunitylabdhub.commons.models.metadata.Metadata;
import it.smartcommunitylabdhub.commons.models.status.Status;
import it.smartcommunitylabdhub.core.specs.SpecRegistryImpl;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class EntityBaseConfig {

    @Bean
    SpecRegistryImpl<Metadata> metadataSpecRegistry() {
        return new SpecRegistryImpl<>(Metadata.class);
    }

    @Bean
    SpecRegistryImpl<Status> statusSpecRegistry() {
        return new SpecRegistryImpl<>(Status.class);
    }
}
