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

package it.smartcommunitylabdhub.core.components.config;

import it.smartcommunitylabdhub.commons.infrastructure.ConfigurationProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Publishes the version of the platform docs matching this build (docs.version of the root pom): a published docs
 * version, which need not follow the version of core. Nothing is published when the version is not set.
 */
@Service
@Slf4j
public class DocsConfigProvider implements ConfigurationProvider {

    private final DocsConfig config;

    public DocsConfigProvider(@Value("${docs.version:}") String version) {
        log.debug("Build configuration for provider...");

        this.config = StringUtils.hasText(version) ? DocsConfig.builder().version(version.trim()).build() : null;

        if (log.isTraceEnabled() && config != null) {
            log.trace("config: {}", config.toJson());
        }
    }

    @Override
    public DocsConfig getConfig() {
        return config;
    }
}
