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

import it.smartcommunitylabdhub.authorization.exceptions.TokenErrorException;
import it.smartcommunitylabdhub.authorization.exceptions.TokenErrors;
import it.smartcommunitylabdhub.authorization.model.AuthorizationRequest;
import it.smartcommunitylabdhub.authorization.model.TokenRequest;
import it.smartcommunitylabdhub.authorization.model.TokenResponse;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.repositories.AuthorizationRequestStore;
import it.smartcommunitylabdhub.authorization.services.TokenService;
import jakarta.validation.constraints.NotNull;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

@Component
@Slf4j
public class AuthorizationCodeGranter implements TokenGranter {

    private String clientId;
    private String clientSecret;

    private AuthorizationRequestStore requestStore;

    private final TokenService tokenService;

    public AuthorizationCodeGranter(TokenService tokenService) {
        Assert.notNull(tokenService, "token service is required");
        this.tokenService = tokenService;
    }

    @Autowired
    public void setClientId(@Value("${jwt.client-id}") String clientId) {
        this.clientId = clientId;
    }

    @Autowired
    public void setClientSecret(@Value("${jwt.client-secret}") String clientSecret) {
        this.clientSecret = clientSecret;
    }

    @Autowired
    public void setRequestStore(AuthorizationRequestStore requestStore) {
        this.requestStore = requestStore;
    }

    @Override
    public TokenResponse grant(@NotNull Map<String, String> parameters, Authentication authentication) {
        //auth token requires client authentication either basic or pkce
        if (
            authentication == null ||
            (!(authentication instanceof UsernamePasswordAuthenticationToken) &&
                !(authentication instanceof AnonymousAuthenticationToken))
        ) {
            throw new InsufficientAuthenticationException("Invalid or missing authentication");
        }

        String cId = null;
        if (authentication instanceof UsernamePasswordAuthenticationToken) {
            UsernamePasswordAuthenticationToken auth = (UsernamePasswordAuthenticationToken) authentication;
            //validate only name
            cId = auth.getName();
        } else if (authentication instanceof AnonymousAuthenticationToken) {
            //validate client and secret
            cId = parameters.get(OAuth2ParameterNames.CLIENT_ID);

            //require PKCE or client secret, we validate later
            String pkce = parameters.get(PkceParameterNames.CODE_VERIFIER);
            String cSecret = parameters.get(OAuth2ParameterNames.CLIENT_SECRET);

            if (clientSecret != null && StringUtils.hasText(cSecret) && !clientSecret.equals(cSecret)) {
                throw new InsufficientAuthenticationException("Invalid client authentication");
            }

            if (!StringUtils.hasText(cSecret) && !StringUtils.hasText(pkce)) {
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

        String code = parameters.get(OAuth2ParameterNames.CODE);
        if (!StringUtils.hasText(code)) {
            throw TokenErrors.invalidRequest("missing code");
        }

        //secret auth
        String cid = parameters.get(OAuth2ParameterNames.CLIENT_ID);
        if (cid == null) {
            throw TokenErrors.invalidRequest("missing client_id");
        }
        if (!cid.equals(clientId)) {
            throw TokenErrors.invalidClient("invalid client_id");
        }

        String cSecret = parameters.get(OAuth2ParameterNames.CLIENT_SECRET);
        if (cSecret != null && !cSecret.equals(clientSecret)) {
            throw new InsufficientAuthenticationException("Invalid client authentication");
        }

        String redirectUri = parameters.get(OAuth2ParameterNames.REDIRECT_URI);
        if (redirectUri == null) {
            throw TokenErrors.invalidRequest("missing redirect_uri");
        }

        String codeVerifier = parameters.get(PkceParameterNames.CODE_VERIFIER);

        TokenRequest tokenRequest = TokenRequest.builder()
            .clientId(cid)
            .code(code)
            .redirectUri(redirectUri)
            .codeVerifier(codeVerifier)
            .build();

        if (log.isTraceEnabled()) {
            log.trace("token request: {}", tokenRequest);
        }

        //recover request from key
        AuthorizationRequest request = requestStore.find(tokenRequest);
        if (request == null) {
            throw TokenErrors.invalidGrant("invalid code");
        }

        if (!request.getClientId().equals(cid) || !request.getRedirectUri().equals(redirectUri)) {
            //mismatch
            throw TokenErrors.invalidGrant("invalid code");
        }

        //check code
        if (!code.equals(request.getCode())) {
            throw TokenErrors.invalidGrant("invalid code");
        }

        //check PKCE
        String codeChallenge = request.getCodeChallenge();
        String codeChallengeMethod = request.getCodeChallengeMethod();

        if (codeChallengeMethod != null && !"S256".equals(codeChallengeMethod)) {
            throw TokenErrors.invalidGrant("invalid code challenge method");
        }

        if (StringUtils.hasText(codeVerifier) && !StringUtils.hasText(codeChallenge)) {
            throw TokenErrors.invalidGrant("invalid code challenge");
        }

        //a challenge sent with the authorization request *must* be verified (RFC 7636 §4.6), client secret or not
        if (StringUtils.hasText(codeChallenge) && !StringUtils.hasText(codeVerifier)) {
            throw TokenErrors.invalidGrant("missing code verifier");
        }

        if (
            StringUtils.hasText(codeVerifier) &&
            StringUtils.hasText(codeChallenge) &&
            !createS256Hash(codeVerifier).equals(codeChallenge)
        ) {
            //invalid verifier
            throw TokenErrors.invalidGrant("invalid code verifier");
        }

        //space separated (RFC 6749 §3.3)
        List<String> requested = Arrays.asList(StringUtils.tokenizeToStringArray(request.getScope(), " "));
        boolean withCredentials = requested.contains(TokenService.SCOPE_CREDENTIALS);
        boolean withRefresh = requested.contains(TokenService.SCOPE_OFFLINE_ACCESS);

        //interactive login: always with token management and mcp
        //TODO re-evaluate to let upstream decide when token management is available
        boolean withTokens = true;
        boolean withMcp = true;

        //valid request, consume
        UserAuthentication user = requestStore.consume(tokenRequest);
        if (user == null) {
            //concurrently consumed?
            throw TokenErrors.invalidGrant("invalid code");
        }

        log.debug("auth code token request for {}", cid);

        try {
            if (!user.isAuthenticated()) {
                throw TokenErrors.invalidGrant("invalid code");
            }

            //generate full credentials + new refresh
            return tokenService.generateAccessToken(
                user,
                withCredentials,
                withRefresh,
                false,
                withTokens,
                withMcp,
                null,
                type().getValue(),
                null
            );
        } catch (TokenErrorException | AuthenticationServiceException e) {
            //grant errors as they are, internal failures are not a rejected grant
            throw e;
        } catch (AuthenticationException ae) {
            throw TokenErrors.invalidGrant("invalid code");
        }
    }

    @Override
    public AuthorizationGrantType type() {
        return AuthorizationGrantType.AUTHORIZATION_CODE;
    }

    private static String createS256Hash(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            return "______ERROR";
        }
    }
}
