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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import io.modelcontextprotocol.server.transport.ServerHttpHeaderValidator;
import io.modelcontextprotocol.spec.McpSchema;
import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.mcp.docs.Docs;
import it.smartcommunitylabdhub.mcp.tools.McpErrors;
import it.smartcommunitylabdhub.mcp.tools.McpTool;
import it.smartcommunitylabdhub.mcp.tools.McpToolException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.util.StringUtils;

/**
 * MCP server: streamable HTTP, stateless, served at {@link #MCP_PATH} by the servlet transport of the MCP Java SDK.
 * Tools run on the request thread ({@code immediateExecution}), within the security context of the request.
 */
@Configuration
@Slf4j
public class McpServerConfig {

    public static final String MCP_PATH = "/mcp";
    private static final String INSTRUCTIONS = "classpath:mcp/instructions.md";
    //appended when the docs are built into the jar
    private static final String INSTRUCTIONS_DOCS = "classpath:mcp/instructions-docs.md";

    //protocol messages: a plain mapper, independent of the application's settings
    private final McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(new ObjectMapper());

    @Bean
    HttpServletStatelessServerTransport mcpTransport(
        ApplicationProperties applicationProperties,
        @Value("${security.api.cors.origins:}") String corsOrigins
    ) {
        return HttpServletStatelessServerTransport
            .builder()
            .jsonMapper(jsonMapper)
            .messageEndpoint(MCP_PATH)
            .httpHeaderValidator(originValidator(applicationProperties.getEndpoint(), corsOrigins))
            .build();
    }

    @Bean
    McpStatelessSyncServer mcpServer(
        HttpServletStatelessServerTransport mcpTransport,
        ApplicationProperties applicationProperties,
        ResourceLoader resourceLoader,
        List<McpTool> tools,
        Docs docs,
        ObjectMapper objectMapper
    ) {
        //tool results are serialized as the api does, with the application mapper
        List<McpStatelessServerFeatures.SyncToolSpecification> specs = tools
            .stream()
            .filter(McpTool::enabled)
            .map(tool ->
                new McpStatelessServerFeatures.SyncToolSpecification(tool.definition(jsonMapper), (ctx, request) ->
                    call(tool, request, objectMapper)
                )
            )
            .toList();

        return McpServer
            .sync(mcpTransport)
            .jsonMapper(jsonMapper)
            .serverInfo(applicationProperties.getName(), String.valueOf(applicationProperties.getVersion()))
            .instructions(instructions(resourceLoader, docs))
            .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
            .tools(specs)
            //arguments are checked by the tools, refusals in the mcp error shape
            .validateToolInputs(false)
            //tools on the request thread: security context, owner context and turns as on any request
            .immediateExecution(true)
            .build();
    }

    /*
     * Every refusal is a tool result with isError (nothing written), so the model can correct itself
     */
    private static McpSchema.CallToolResult call(
        McpTool tool,
        McpSchema.CallToolRequest request,
        ObjectMapper objectMapper
    ) {
        try {
            Object payload = tool.call(request.arguments());
            return McpSchema.CallToolResult
                .builder()
                .addTextContent(objectMapper.writeValueAsString(payload))
                .isError(false)
                .build();
        } catch (Exception e) {
            McpToolException error = McpErrors.map(e);
            String text;
            try {
                text = objectMapper.writeValueAsString(McpErrors.payload(error));
            } catch (JsonProcessingException je) {
                text = "{\"error\":\"internal\",\"message\":\"internal error\",\"retryable\":false}";
            }
            return McpSchema.CallToolResult.builder().addTextContent(text).isError(true).build();
        }
    }

    @Bean
    ServletRegistrationBean<HttpServletStatelessServerTransport> mcpServlet(
        HttpServletStatelessServerTransport mcpTransport
    ) {
        ServletRegistrationBean<HttpServletStatelessServerTransport> registration = new ServletRegistrationBean<>(
            mcpTransport,
            MCP_PATH
        );
        registration.setName("mcp");
        registration.setAsyncSupported(true);
        return registration;
    }

    /*
     * Origin (streamable HTTP, against DNS rebinding): the configured CORS origins plus core itself, as the console
     * may be served by core. Requests without Origin (non browser clients) pass.
     */
    private static ServerHttpHeaderValidator originValidator(String endpoint, String corsOrigins) {
        List<String> origins = new ArrayList<>(StringUtils.commaDelimitedListToSet(corsOrigins));
        if (origins.contains("*")) {
            return ServerHttpHeaderValidator.NOOP;
        }

        String self = origin(endpoint);
        if (self != null) {
            origins.add(self);
        }

        return DefaultServerTransportSecurityValidator.builder().allowedOrigins(origins).build();
    }

    private static String origin(String endpoint) {
        if (!StringUtils.hasText(endpoint)) {
            return null;
        }
        try {
            URI uri = URI.create(endpoint);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() != -1 ? ":" + uri.getPort() : "");
        } catch (IllegalArgumentException e) {
            log.warn("invalid application endpoint {}: not allowed as MCP origin", endpoint);
            return null;
        }
    }

    private static String instructions(ResourceLoader resourceLoader, Docs docs) {
        String text = read(resourceLoader, INSTRUCTIONS);
        if (docs.present()) {
            text = text.stripTrailing() + "\n" + read(resourceLoader, INSTRUCTIONS_DOCS);
        }
        return text;
    }

    private static String read(ResourceLoader resourceLoader, String location) {
        Resource resource = resourceLoader.getResource(location);
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("missing MCP instructions " + location, e);
        }
    }
}
