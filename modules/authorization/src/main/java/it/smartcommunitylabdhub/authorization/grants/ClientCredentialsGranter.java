/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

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

package it.smartcommunitylabdhub.authorization.grants;

import it.smartcommunitylabdhub.authorization.UserAuthenticationManager;
import it.smartcommunitylabdhub.authorization.UserAuthenticationManagerBuilder;
import it.smartcommunitylabdhub.authorization.exceptions.TokenErrors;
import it.smartcommunitylabdhub.authorization.model.TokenResponse;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.providers.NoOpAuthenticationProvider;
import it.smartcommunitylabdhub.authorization.services.TokenService;
import jakarta.validation.constraints.NotNull;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

@Component
@Slf4j
public class ClientCredentialsGranter implements TokenGranter {

    private String clientId;
    private String clientSecret;

    private final TokenService tokenService;

    private UserAuthenticationManager authenticationManager;

    @Autowired
    public void setAuthenticationManagerBuilder(UserAuthenticationManagerBuilder authenticationManagerBuilder) {
        this.authenticationManager = authenticationManagerBuilder.build(new NoOpAuthenticationProvider());
    }

    public ClientCredentialsGranter(TokenService jwtTokenService) {
        Assert.notNull(jwtTokenService, "token service is required");
        this.tokenService = jwtTokenService;
    }

    @Autowired
    public void setClientId(@Value("${jwt.client-id}") String clientId) {
        this.clientId = clientId;
    }

    @Autowired
    public void setClientSecret(@Value("${jwt.client-secret}") String clientSecret) {
        this.clientSecret = clientSecret;
    }

    @Override
    public TokenResponse grant(@NotNull Map<String, String> parameters, Authentication authentication) {
        //client credentials *requires* basic auth or form auth
        if (
            authentication == null ||
            (!(authentication instanceof UsernamePasswordAuthenticationToken) &&
                !(authentication instanceof AnonymousAuthenticationToken))
        ) {
            throw new InsufficientAuthenticationException("Invalid or missing authentication");
        }

        //for client credentials to mimic admin user client *must* match authenticated user
        String cId = null;
        if (authentication instanceof UsernamePasswordAuthenticationToken) {
            UsernamePasswordAuthenticationToken auth = (UsernamePasswordAuthenticationToken) authentication;
            //validate only name
            cId = auth.getName();
        } else if (authentication instanceof AnonymousAuthenticationToken) {
            //validate client and secret
            cId = parameters.get(OAuth2ParameterNames.CLIENT_ID);
            String cSecret = parameters.get(OAuth2ParameterNames.CLIENT_SECRET);

            if (clientSecret == null || !clientSecret.equals(cSecret)) {
                throw new InsufficientAuthenticationException("Invalid client authentication");
            }
        }

        if (clientId != null && !clientId.equals(cId)) {
            throw new InsufficientAuthenticationException("Invalid client authentication");
        }

        //sanity check
        String grantType = parameters.get(OAuth2ParameterNames.GRANT_TYPE);
        if (!type().getValue().equals(grantType)) {
            throw TokenErrors.unsupportedGrantType("invalid grant type");
        }

        //space separated (RFC 6749 §3.3)
        List<String> requested = Arrays.asList(
            StringUtils.tokenizeToStringArray(parameters.get(OAuth2ParameterNames.SCOPE), " ")
        );
        boolean withCredentials = requested.contains(TokenService.SCOPE_CREDENTIALS);

        log.debug("client token request for {}", authentication.getName());

        //generate as client user: roles (admin) assigned to the client by the startup configuration
        UserAuthentication user = authenticationManager.login(clientId);

        //full credentials without refresh
        //not an interactive login: no token management, no mcp (granted by default at the boundary for now)
        return tokenService.generateAccessToken(user, withCredentials, false, false, false, false, null, type().getValue(), null);
    }

    @Override
    public AuthorizationGrantType type() {
        return AuthorizationGrantType.CLIENT_CREDENTIALS;
    }
}
