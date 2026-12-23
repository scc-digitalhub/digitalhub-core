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
import it.smartcommunitylabdhub.authorization.model.TokenResponse;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.providers.NoOpAuthenticationProvider;
import it.smartcommunitylabdhub.authorization.services.JwtTokenService;
import it.smartcommunitylabdhub.authorization.services.TokenService;
import it.smartcommunitylabdhub.commons.config.SecurityProperties;
import it.smartcommunitylabdhub.commons.config.SecurityProperties.JwtAuthenticationProperties;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.OpaqueTokenAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionAuthenticatedPrincipal;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

@Component
@Slf4j
public class TokenExchangeGranter implements TokenGranter, InitializingBean {

    public static final String ACCESS_TOKEN_TYPE = "urn:ietf:params:oauth:token-type:access_token";
    public static final String PAT_TYPE = "urn:ietf:params:oauth:token-type:pat";

    private String clientId;
    private SecurityProperties securityProperties;
    //verifies the subject token (boundary), then the identity is resolved by the user manager
    private ProviderManager verifier;
    private UserAuthenticationManager authenticationManager;
    private UserAuthenticationManagerBuilder authenticationManagerBuilder;

    private JwtTokenService jwtTokenService;

    private final TokenService tokenService;

    public TokenExchangeGranter(TokenService jwtTokenService) {
        Assert.notNull(jwtTokenService, "token service is required");
        this.tokenService = jwtTokenService;
    }

    @Autowired
    public void setSecurityProperties(SecurityProperties securityProperties) {
        this.securityProperties = securityProperties;
    }

    @Autowired
    public void setClientId(@Value("${jwt.client-id}") String clientId) {
        this.clientId = clientId;
    }

    @Autowired
    public void setAuthenticationManagerBuilder(UserAuthenticationManagerBuilder authenticationManagerBuilder) {
        this.authenticationManagerBuilder = authenticationManagerBuilder;
    }

    @Autowired
    public void setJwtTokenService(JwtTokenService jwtTokenService) {
        this.jwtTokenService = jwtTokenService;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        Assert.notNull(securityProperties, "security properties are required");
        Assert.notNull(authenticationManagerBuilder, "auth manager builder is required");

        List<AuthenticationProvider> providers = new ArrayList<>();

        //internal provider
        if (jwtTokenService != null) {
            JwtAuthenticationProvider coreJwtAuthProvider = new JwtAuthenticationProvider(jwtTokenService.getDecoder());
            coreJwtAuthProvider.setJwtAuthenticationConverter(jwtTokenService.getAuthenticationConverter());
            providers.add(coreJwtAuthProvider);

            // enable PAT auth provider
            OpaqueTokenAuthenticationProvider patAuthProvider = new OpaqueTokenAuthenticationProvider(
                jwtTokenService.getPersonalAccessTokenIntrospector()
            );
            patAuthProvider.setAuthenticationConverter(jwtTokenService.getPersonalAccessTokenConverter());
            providers.add(patAuthProvider);
        }

        //build ext provider when supported
        if (securityProperties.isJwtAuthEnabled()) {
            JwtAuthenticationProperties props = securityProperties.getJwt();

            JwtDecoder decoder = jwtDecoder(props.getIssuerUri(), props.getAudience());
            JwtAuthenticationProvider provider = new JwtAuthenticationProvider(decoder);
            provider.setJwtAuthenticationConverter((Jwt jwt) -> {
                Set<GrantedAuthority> authorities = new HashSet<>();
                authorities.add(new SimpleGrantedAuthority("ROLE_USER"));

                //read roles from token
                if (StringUtils.hasText(props.getClaim()) && jwt.hasClaim(props.getClaim())) {
                    List<String> roles = jwt.getClaimAsStringList(props.getClaim());
                    if (roles != null) {
                        roles.forEach(r -> {
                            if ("ROLE_ADMIN".equals(r) || r.contains(":")) {
                                //use as is
                                authorities.add(new SimpleGrantedAuthority(r));
                            } else {
                                //derive a scoped USER role
                                authorities.add(new SimpleGrantedAuthority(r + ":ROLE_USER"));
                            }
                        });
                    }
                }

                //principalName
                String username = jwt.getClaimAsString(props.getUsername());

                //fallback to SUB if missing
                if (!StringUtils.hasText(username)) {
                    username = jwt.getSubject();
                }

                return new JwtAuthenticationToken(jwt, authorities, username);
            });

            providers.add(provider);
        }

        //build verifier and identity resolver
        if (!providers.isEmpty()) {
            this.verifier = new ProviderManager(providers);
            this.authenticationManager = authenticationManagerBuilder.build(new NoOpAuthenticationProvider());
        }
    }

    private static JwtDecoder jwtDecoder(String issuer, String audience) {
        NimbusJwtDecoder jwtDecoder = NimbusJwtDecoder.withIssuerLocation(issuer).build();

        OAuth2TokenValidator<Jwt> audienceValidator = new JwtClaimValidator<List<String>>(
            JwtClaimNames.AUD,
            (aud -> aud != null && aud.contains(audience))
        );

        OAuth2TokenValidator<Jwt> withIssuer = JwtValidators.createDefaultWithIssuer(issuer);
        OAuth2TokenValidator<Jwt> withAudience = new DelegatingOAuth2TokenValidator<>(withIssuer, audienceValidator);
        jwtDecoder.setJwtValidator(withAudience);

        return jwtDecoder;
    }

    @Override
    public TokenResponse grant(@NotNull Map<String, String> parameters, Authentication authentication) {
        if (verifier == null || authenticationManager == null) {
            throw TokenErrors.unsupportedGrantType("token exchange not enabled");
        }

        //token exchange *requires* basic auth OR anonymous
        if (
            authentication == null ||
            (!(authentication instanceof UsernamePasswordAuthenticationToken) &&
                !(authentication instanceof AnonymousAuthenticationToken))
        ) {
            throw new InsufficientAuthenticationException("Invalid or missing authentication");
        }

        if (authentication instanceof UsernamePasswordAuthenticationToken) {
            //client *must* match authenticated user
            UsernamePasswordAuthenticationToken clientAuth = (UsernamePasswordAuthenticationToken) authentication;
            if (clientId != null && !clientId.equals(clientAuth.getName())) {
                throw new InsufficientAuthenticationException("Invalid client authentication");
            }
        }

        //sanity check
        String grantType = parameters.get(OAuth2ParameterNames.GRANT_TYPE);
        if (!type().getValue().equals(grantType)) {
            throw TokenErrors.unsupportedGrantType("invalid grant type");
        }

        String cid = parameters.get("client_id");
        if (cid != null && !cid.equals(clientId)) {
            throw TokenErrors.invalidClient("invalid client_id");
        }

        //space separated, RFC 6749 §3.3
        List<String> requested = Arrays.asList(
            StringUtils.tokenizeToStringArray(parameters.get(OAuth2ParameterNames.SCOPE), " ")
        );
        boolean withCredentials = requested.contains(TokenService.SCOPE_CREDENTIALS);
        boolean withRefresh = requested.contains(TokenService.SCOPE_OFFLINE_ACCESS);

        // never token management: not an interactive login
        boolean withTokens = false;
        //mcp only when requested, within the subject token's scopes
        boolean withMcp = requested.contains(TokenService.SCOPE_MCP);

        //validate token
        String token = parameters.get("subject_token");
        if (token == null) {
            throw TokenErrors.invalidRequest("missing subject_token");
        }
        String subjectTokenType = parameters.getOrDefault("subject_token_type", ACCESS_TOKEN_TYPE);
        if (!ACCESS_TOKEN_TYPE.equals(subjectTokenType) && !PAT_TYPE.equals(subjectTokenType)) {
            throw TokenErrors.invalidRequest("unsupported subject_token_type");
        }

        //exchange issues only access tokens: personal access tokens are created via API, never derived
        String tokenType = parameters.getOrDefault("requested_token_type", ACCESS_TOKEN_TYPE);
        if (!ACCESS_TOKEN_TYPE.equals(tokenType)) {
            throw TokenErrors.invalidRequest("unsupported requested_token_type");
        }

        log.debug("exchange token request for {}", tokenType);
        if (log.isTraceEnabled()) {
            log.trace("subject token {}", token);
        }

        try {
            BearerTokenAuthenticationToken request = new BearerTokenAuthenticationToken(token);

            //verify the subject token: checks are on the verified token, never on the identity
            Authentication auth;
            try {
                auth = verifier.authenticate(request);
            } catch (JwtTokenServiceException e) {
                if (e.isStoreFailure()) {
                    //failure of core, not a rejected token
                    throw e;
                }
                //personal access token rejected (expired, no user)
                throw TokenErrors.invalidRequest("invalid subject_token");
            }
            if (auth == null || !auth.isAuthenticated()) {
                throw TokenErrors.invalidRequest("invalid subject_token");
            }

            log.debug("exchange token request resolved for {} via provider", auth.getName());

            //internal access token, if any
            Jwt coreJwt =
                auth instanceof JwtAuthenticationToken jwtAuth &&
                jwtTokenService != null &&
                jwtTokenService.getIssuer().equals(jwtAuth.getToken().getClaimAsString(JwtClaimNames.ISS))
                    ? jwtAuth.getToken()
                    : null;

            //no exchange for internal token
            if (coreJwt != null) {
                throw TokenErrors.invalidRequest("invalid subject_token");
            }

            //token is valid, resolve the identity (login) as context for generation
            UserAuthentication user = authenticationManager.authenticate(auth);

            //personal access token, as verified (opaque, issued by core) whatever the declared type: never wider than
            //its stored scopes, read from the verified token, no refresh token; its restrictions (`api:read`,
            //`project:foo`) are carried to the access token
            List<String> stored = null;
            if (
                auth instanceof BearerTokenAuthentication pat &&
                pat.getPrincipal() instanceof OAuth2IntrospectionAuthenticatedPrincipal principal &&
                jwtTokenService != null &&
                jwtTokenService.getIssuer().equals(principal.getClaimAsString(OAuth2TokenIntrospectionClaimNames.ISS))
            ) {
                stored = principal.getScopes() != null ? principal.getScopes() : List.of();
                withCredentials = withCredentials && stored.contains(TokenService.SCOPE_CREDENTIALS);
                withMcp = withMcp && stored.contains(TokenService.SCOPE_MCP);
                withRefresh = false;
            }

            TokenResponse response = tokenService.generateAccessToken(
                user,
                withCredentials,
                withRefresh,
                false,
                withTokens,
                withMcp,
                stored,
                type().getValue(),
                null
            );
            response.setIssuedTokenType(ACCESS_TOKEN_TYPE);

            return response;
        } catch (TokenErrorException | AuthenticationServiceException e) {
            //grant errors as they are, internal failures are not a rejected grant
            throw e;
        } catch (AuthenticationException ae1) {
            //subject token invalid or unacceptable: invalid_request (RFC 8693 §2.2.2)
            throw TokenErrors.invalidRequest("invalid subject_token");
        }
    }

    @Override
    public AuthorizationGrantType type() {
        return AuthorizationGrantType.TOKEN_EXCHANGE;
    }
}
