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

import it.smartcommunitylabdhub.authorization.services.TokenService;
import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.commons.config.SecurityProperties;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * OAuth 2.0 Protected Resource Metadata (RFC 9728) of the MCP endpoint, at the well-known address of the resource
 * {@code <endpoint>/mcp}. Core is its own authorization server. Served only when authentication is required and the
 * application endpoint is known, as the authorization server metadata.
 */
@RestController
public class McpResourceMetadataEndpoint {

    public static final String METADATA_PATH = "/.well-known/oauth-protected-resource" + McpServerConfig.MCP_PATH;

    @Autowired
    private ApplicationProperties applicationProperties;

    @Autowired
    private SecurityProperties securityProperties;

    @Value("${jwt.cache-control}")
    private String cacheControl;

    @GetMapping(value = METADATA_PATH)
    public ResponseEntity<Map<String, Object>> getMetadata() {
        String endpoint = applicationProperties.getEndpoint();
        if (!securityProperties.isRequired() || !StringUtils.hasText(endpoint)) {
            throw new UnsupportedOperationException();
        }

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("resource", endpoint + McpServerConfig.MCP_PATH);
        metadata.put("authorization_servers", List.of(endpoint));
        metadata.put("scopes_supported", List.of(TokenService.SCOPE_MCP));
        metadata.put("bearer_methods_supported", List.of("header"));

        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, cacheControl).body(metadata);
    }

    /**
     * Absolute url of the metadata, null without an application endpoint
     */
    @Nullable
    public static String metadataUrl(@Nullable String endpoint) {
        return StringUtils.hasText(endpoint) ? endpoint + METADATA_PATH : null;
    }
}
