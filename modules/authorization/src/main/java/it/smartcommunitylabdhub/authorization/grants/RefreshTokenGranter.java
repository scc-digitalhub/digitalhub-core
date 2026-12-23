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
import it.smartcommunitylabdhub.authorization.exceptions.JwtTokenServiceException;
import it.smartcommunitylabdhub.authorization.exceptions.TokenErrorException;
import it.smartcommunitylabdhub.authorization.exceptions.TokenErrors;
import it.smartcommunitylabdhub.authorization.model.RefreshToken;
import it.smartcommunitylabdhub.authorization.model.TokenResponse;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.providers.NoOpAuthenticationProvider;
import it.smartcommunitylabdhub.authorization.services.JwtTokenService;
import it.smartcommunitylabdhub.authorization.services.TokenService;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

@Component
@Slf4j
public class RefreshTokenGranter implements TokenGranter {

    private String clientId;

    private final TokenService tokenService;
    private final JwtTokenService jwtTokenService;

    public RefreshTokenGranter(TokenService tokenService, JwtTokenService jwtTokenService) {
        Assert.notNull(tokenService, "token service is required");
        Assert.notNull(jwtTokenService, "token service is required");
        this.tokenService = tokenService;
        this.jwtTokenService = jwtTokenService;
    }

    private UserAuthenticationManager authenticationManager;

    @Autowired
    public void setClientId(@Value("${jwt.client-id}") String clientId) {
        this.clientId = clientId;
    }

    @Autowired
    public void setAuthenticationManagerBuilder(UserAuthenticationManagerBuilder authenticationManagerBuilder) {
        this.authenticationManager = authenticationManagerBuilder.build(new NoOpAuthenticationProvider());
    }

    @Override
    public TokenResponse grant(@NotNull Map<String, String> parameters, Authentication authentication) {
        //refresh token is usable without credentials
        //if provided client *must* match authenticated user
        if (authentication != null && authentication instanceof UsernamePasswordAuthenticationToken) {
            UsernamePasswordAuthenticationToken auth = (UsernamePasswordAuthenticationToken) authentication;
            if (clientId != null && !clientId.equals(auth.getName())) {
                throw new InsufficientAuthenticationException("Invalid client authentication");
            }
        }

        //sanity check
        String grantType = parameters.get(OAuth2ParameterNames.GRANT_TYPE);
        if (!type().getValue().equals(grantType)) {
            throw TokenErrors.unsupportedGrantType("invalid grant type");
        }

        String token = parameters.get(OAuth2ParameterNames.REFRESH_TOKEN);
        if (token == null) {
            throw TokenErrors.invalidRequest("missing refresh_token");
        }

        String cid = parameters.get(OAuth2ParameterNames.CLIENT_ID);
        if (cid == null) {
            throw TokenErrors.invalidRequest("missing client_id");
        }
        if (!cid.equals(clientId)) {
            throw TokenErrors.invalidClient("invalid client_id");
        }

        log.debug("refresh token request for {}", cid);
        if (log.isTraceEnabled()) {
            log.trace("refresh token {}", token);
        }

        try {
            // Consume refresh token: unknown, already used or expired tokens are rejected
            RefreshToken refreshToken;
            try {
                refreshToken = jwtTokenService.consume(token);
            } catch (JwtTokenServiceException e) {
                if (e.isStoreFailure()) {
                    //failure of core, not a rejected token: the client keeps it
                    throw e;
                }
                throw TokenErrors.invalidGrant(e.getMessage());
            }
            String username = refreshToken.getUser();
            if (!StringUtils.hasText(username)) {
                throw TokenErrors.invalidGrant("invalid refresh_token");
            }

            //never wider than the stored scopes (RFC 6749 §6)
            Set<String> scopes = scopes(refreshToken.getScopes(), parameters.get(OAuth2ParameterNames.SCOPE));
            boolean withCredentials = scopes.contains(TokenService.SCOPE_CREDENTIALS);
            boolean withTokens = scopes.contains(TokenService.SCOPE_TOKENS);
            boolean withMcp = scopes.contains(TokenService.SCOPE_MCP);

            //refresh is a login: rebuild the identity from the user record
            UserAuthentication user = authenticationManager.login(username);

            //new access token + new refresh
            //the refresh token presented, by id
            return tokenService.generateAccessToken(
                user,
                withCredentials,
                true,
                false,
                withTokens,
                withMcp,
                null,
                type().getValue(),
                refreshToken.getId()
            );
        } catch (TokenErrorException | AuthenticationServiceException e) {
            //grant errors as they are, internal failures are not a rejected grant
            throw e;
        } catch (AuthenticationException ae) {
            //user no longer valid
            throw TokenErrors.invalidGrant("invalid refresh_token");
        }
    }

    @Override
    public AuthorizationGrantType type() {
        return AuthorizationGrantType.REFRESH_TOKEN;
    }

    private static Set<String> scopes(@Nullable Set<String> stored, @Nullable String requested) {
        Set<String> granted;
        if (stored == null || stored.isEmpty()) {
            //issued before scopes were stored: the requested ones as before, never the token management one
            granted = new LinkedHashSet<>(Arrays.asList(StringUtils.tokenizeToStringArray(requested, " ")));
            granted.remove(TokenService.SCOPE_TOKENS);
        } else if (requested == null) {
            //no scope requested: all the stored ones
            granted = new LinkedHashSet<>(stored);
        } else {
            //requested ones (space separated, RFC 6749 §3.3) within the stored ones, token management and mcp kept
            //when granted at login
            granted = new LinkedHashSet<>(Arrays.asList(StringUtils.tokenizeToStringArray(requested, " ")));
            granted.retainAll(stored);
            if (stored.contains(TokenService.SCOPE_TOKENS)) {
                granted.add(TokenService.SCOPE_TOKENS);
            }
            if (stored.contains(TokenService.SCOPE_MCP)) {
                granted.add(TokenService.SCOPE_MCP);
            }
        }

        return granted;
    }
}
