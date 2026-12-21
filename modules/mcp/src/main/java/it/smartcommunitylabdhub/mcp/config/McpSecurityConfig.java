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

import it.smartcommunitylabdhub.authorization.UserAuthenticationManager;
import it.smartcommunitylabdhub.authorization.UserAuthenticationManagerBuilder;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.services.JwtTokenService;
import it.smartcommunitylabdhub.authorization.services.TokenService;
import it.smartcommunitylabdhub.authorization.utils.ScopeUtils;
import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.commons.config.SecurityProperties;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.authentication.OpaqueTokenAuthenticationProvider;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Security for {@code /mcp}: a boundary, authenticated by the same providers and {@link UserAuthenticationManager}
 * as {@code /api/**}, core access tokens and personal access tokens only (no basic). Use is gated by the {@code mcp}
 * scope: any scope derived from it (`mcp:read`) reaches the endpoint, tools check the specific one.
 */
@Configuration
public class McpSecurityConfig {

    public static final int MCP_SECURITY_ORDER = 40;

    @Autowired
    SecurityProperties properties;

    @Autowired
    ApplicationProperties applicationProperties;

    @Autowired(required = false)
    JwtTokenService jwtTokenService;

    @Autowired
    UserAuthenticationManagerBuilder authenticationManagerBuilder;

    @Value("${security.api.cors.origins:}")
    private String corsOrigins;

    @Bean("mcpSecurityFilterChain")
    @Order(MCP_SECURITY_ORDER)
    SecurityFilterChain mcpSecurityFilterChain(HttpSecurity http) throws Exception {
        RequestMatcher reqMatcher = new AntPathRequestMatcher(McpServerConfig.MCP_PATH);
        HttpSecurity securityChain = http
            .securityMatcher(reqMatcher)
            .authorizeHttpRequests(auth -> {
                auth.requestMatchers(reqMatcher).access(mcpAccess()).anyRequest().denyAll();
            })
            // disable request cache
            .requestCache(requestCache -> requestCache.disable())
            //disable csrf
            .csrf(csrf -> csrf.disable())
            // no session, each request is evaluated
            .sessionManagement(management -> management.sessionCreationPolicy(SessionCreationPolicy.STATELESS));

        // cors as the api, for browser clients (console agent)
        securityChain.cors(cors -> {
            if (StringUtils.hasText(corsOrigins)) {
                cors.configurationSource(corsConfigurationSource(corsOrigins));
            } else {
                cors.disable();
            }
        });

        //no or invalid token: 401 with the resource metadata (RFC 9728), so MCP clients can start OAuth
        AuthenticationEntryPoint entryPoint = bearerEntryPoint(
            McpResourceMetadataEndpoint.metadataUrl(applicationProperties.getEndpoint())
        );

        //authentication (when configured): core access tokens and personal access tokens, never basic
        if (properties.isRequired() && jwtTokenService != null) {
            List<AuthenticationProvider> authProviders = new ArrayList<>();

            JwtAuthenticationProvider coreJwtAuthProvider = new JwtAuthenticationProvider(jwtTokenService.getDecoder());
            coreJwtAuthProvider.setJwtAuthenticationConverter(jwtTokenService.getAuthenticationConverter());
            authProviders.add(coreJwtAuthProvider);

            OpaqueTokenAuthenticationProvider patAuthProvider = new OpaqueTokenAuthenticationProvider(
                jwtTokenService.getPersonalAccessTokenIntrospector()
            );
            patAuthProvider.setAuthenticationConverter(jwtTokenService.getPersonalAccessTokenConverter());
            authProviders.add(patAuthProvider);

            UserAuthenticationManager authManager = authenticationManagerBuilder.build(authProviders);

            securityChain.authenticationManager(authManager);
            //invalid tokens answer as missing ones: 401 pointing to the resource metadata
            securityChain.oauth2ResourceServer(oauth2 ->
                oauth2.authenticationEntryPoint(entryPoint).jwt(jwt -> jwt.authenticationManager(authManager))
            );

            //disable anonymous
            securityChain.anonymous(anon -> anon.disable());
        } else {
            //anonymous user with USER and ADMIN, full api and mcp, as on the api chain
            securityChain.anonymous(anon -> {
                anon.authorities(
                    "ROLE_USER",
                    "ROLE_ADMIN",
                    UserAuthentication.SCOPE_PREFIX + TokenService.SCOPE_API,
                    UserAuthentication.SCOPE_PREFIX + TokenService.SCOPE_MCP
                );
                anon.principal("anonymous");
            });
        }

        securityChain.exceptionHandling(handling -> {
            handling
                .authenticationEntryPoint(entryPoint)
                .accessDeniedHandler(new AccessDeniedHandlerImpl()); // use 403
        });

        return securityChain.build();
    }

    /*
     * 401 with WWW-Authenticate: Bearer, the resource metadata url (when known) and the scope to request
     */
    private static AuthenticationEntryPoint bearerEntryPoint(String metadataUrl) {
        StringBuilder sb = new StringBuilder("Bearer ");
        if (metadataUrl != null) {
            sb.append("resource_metadata=\"").append(metadataUrl).append("\", ");
        }
        sb.append("scope=\"").append(TokenService.SCOPE_MCP).append("\"");
        String header = sb.toString();

        return (request, response, authException) -> {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, header);
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
        };
    }

    /*
     * USER role and a scope whose base is mcp (`mcp`, `mcp:read`, ...)
     */
    private static AuthorizationManager<RequestAuthorizationContext> mcpAccess() {
        return (supplier, context) -> {
            Authentication auth = supplier.get();
            if (auth == null || !auth.isAuthenticated()) {
                return new AuthorizationDecision(false);
            }

            List<String> authorities = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList();
            boolean user = authorities.contains("ROLE_USER");
            boolean mcp = authorities
                .stream()
                .filter(a -> a != null && a.startsWith(UserAuthentication.SCOPE_PREFIX))
                .map(a -> a.substring(UserAuthentication.SCOPE_PREFIX.length()))
                .anyMatch(s -> TokenService.SCOPE_MCP.equals(ScopeUtils.base(s)));

            return new AuthorizationDecision(user && mcp);
        };
    }

    private static CorsConfigurationSource corsConfigurationSource(String origins) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOriginPatterns(new ArrayList<>(StringUtils.commaDelimitedListToSet(origins)));
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "DELETE"));
        configuration.setAllowedHeaders(Arrays.asList("*"));
        configuration.setExposedHeaders(Arrays.asList("authorization"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration(McpServerConfig.MCP_PATH, configuration);
        return source;
    }
}
