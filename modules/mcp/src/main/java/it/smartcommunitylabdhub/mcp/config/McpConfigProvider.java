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

package it.smartcommunitylabdhub.mcp.config;

import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.commons.infrastructure.ConfigurationProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * Publishes the MCP endpoint: its presence says the server is available. Without an application endpoint
 * there is no absolute url to publish, and the key is left out.
 */
@Component
@Slf4j
public class McpConfigProvider implements ConfigurationProvider {

    private final McpConfig config;

    public McpConfigProvider(ApplicationProperties properties) {
        Assert.notNull(properties, "properties can not be null");

        String endpoint = properties.getEndpoint();
        this.config = McpConfig
            .builder()
            .endpoint(StringUtils.hasText(endpoint) ? endpoint + McpServerConfig.MCP_PATH : null)
            .build();

        if (log.isTraceEnabled()) {
            log.trace("config: {}", config.toJson());
        }
    }

    @Override
    public McpConfig getConfig() {
        return config;
    }
}
