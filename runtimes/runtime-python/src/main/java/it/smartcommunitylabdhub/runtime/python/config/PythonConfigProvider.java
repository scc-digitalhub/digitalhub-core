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

import it.smartcommunitylabdhub.commons.infrastructure.ConfigurationProvider;
import it.smartcommunitylabdhub.runtime.python.model.PythonVersion;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * Public configuration of the python runtime: the python versions functions can use.
 * A version is available only when every image the runners need is configured for it.
 */
@Slf4j
@Component
public class PythonConfigProvider implements ConfigurationProvider {

    private final PythonRuntimeConfig config;

    public PythonConfigProvider(@Qualifier("pythonProperties") PythonProperties properties) {
        Assert.notNull(properties, "properties can not be null");

        log.debug("Build configuration for provider...");
        List<String> versions = Arrays
            .stream(PythonVersion.values())
            .filter(v ->
                hasImage(properties.getImages(), v) &&
                hasImage(properties.getBaseImages(), v) &&
                hasImage(properties.getServerlessImages(), v)
            )
            .map(PythonVersion::getVersion)
            .toList();

        this.config = versions.isEmpty() ? null : PythonRuntimeConfig.builder().pythonVersions(versions).build();

        if (log.isTraceEnabled() && config != null) {
            log.trace("config: {}", config.toJson());
        }
    }

    private static boolean hasImage(Map<String, String> images, PythonVersion version) {
        return images != null && StringUtils.hasText(images.get(version.name()));
    }

    @Override
    public PythonRuntimeConfig getConfig() {
        return config;
    }
}
