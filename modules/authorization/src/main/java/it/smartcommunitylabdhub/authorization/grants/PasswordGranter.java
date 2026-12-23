/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.authorization.grants;

import it.smartcommunitylabdhub.authorization.UserAuthenticationManager;
import it.smartcommunitylabdhub.authorization.UserAuthenticationManagerBuilder;
import it.smartcommunitylabdhub.authorization.exceptions.TokenErrorException;
import it.smartcommunitylabdhub.authorization.exceptions.TokenErrors;
import it.smartcommunitylabdhub.authorization.model.TokenResponse;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.providers.NoOpAuthenticationProvider;
import it.smartcommunitylabdhub.authorization.services.TokenService;
import it.smartcommunitylabdhub.authorization.utils.UserAuthenticationHelper;
import it.smartcommunitylabdhub.commons.audit.AuditPublisher;
import it.smartcommunitylabdhub.commons.config.SecurityProperties;
import jakarta.validation.constraints.NotNull;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * Resource owner password grant: basic users authenticate TO core with username and password and always get a core
 * token back. The login resolves the identity from the user record, as any other login.
 */
@Component
@Slf4j
public class PasswordGranter implements TokenGranter, InitializingBean {

    public static final AuthorizationGrantType PASSWORD = new AuthorizationGrantType("password");

    private String clientId;
    private SecurityProperties securityProperties;

    //verifies the credentials (boundary), then the identity is resolved by the user manager
    private ProviderManager verifier;
    private UserAuthenticationManager authenticationManager;
    private UserAuthenticationManagerBuilder authenticationManagerBuilder;

    private final TokenService tokenService;

    public PasswordGranter(TokenService tokenService) {
        Assert.notNull(tokenService, "token service is required");
        this.tokenService = tokenService;
    }

    private AuditPublisher auditPublisher;

    @Autowired(required = false)
    public void setAuditPublisher(AuditPublisher auditPublisher) {
        this.auditPublisher = auditPublisher;
    }

    @Autowired
    public void setClientId(@Value("${jwt.client-id}") String clientId) {
        this.clientId = clientId;
    }

    @Autowired
    public void setSecurityProperties(SecurityProperties securityProperties) {
        this.securityProperties = securityProperties;
    }

    @Autowired
    public void setAuthenticationManagerBuilder(UserAuthenticationManagerBuilder authenticationManagerBuilder) {
        this.authenticationManagerBuilder = authenticationManagerBuilder;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        Assert.notNull(securityProperties, "security properties are required");
        Assert.notNull(authenticationManagerBuilder, "auth manager builder is required");

        if (securityProperties.isBasicAuthEnabled()) {
            //same user as basic auth on the API
            @SuppressWarnings("deprecation")
            UserDetails basic = org.springframework.security.core.userdetails.User.withDefaultPasswordEncoder()
                .username(securityProperties.getBasic().getUsername())
                .password(securityProperties.getBasic().getPassword())
                .roles("USER")
                .build();

            DaoAuthenticationProvider provider = new DaoAuthenticationProvider(new InMemoryUserDetailsManager(basic));
            provider.setPasswordEncoder(PasswordEncoderFactories.createDelegatingPasswordEncoder());

            this.verifier = new ProviderManager(provider);
            this.authenticationManager = authenticationManagerBuilder.build(new NoOpAuthenticationProvider());
        }
    }

    @Override
    public TokenResponse grant(@NotNull Map<String, String> parameters, Authentication authentication) {
        if (verifier == null || authenticationManager == null) {
            throw TokenErrors.unsupportedGrantType("password grant not enabled");
        }

        //public client: if provided, client authentication *must* match
        if (authentication instanceof UsernamePasswordAuthenticationToken clientAuth) {
            if (clientId != null && !clientId.equals(clientAuth.getName())) {
                throw new InsufficientAuthenticationException("Invalid client authentication");
            }
        }

        //sanity check
        String grantType = parameters.get(OAuth2ParameterNames.GRANT_TYPE);
        if (!type().getValue().equals(grantType)) {
            throw TokenErrors.unsupportedGrantType("invalid grant type");
        }

        String cid = parameters.get(OAuth2ParameterNames.CLIENT_ID);
        if (cid == null) {
            throw TokenErrors.invalidRequest("missing client_id");
        }
        if (!cid.equals(clientId)) {
            throw TokenErrors.invalidClient("invalid client_id");
        }

        String username = parameters.get(OAuth2ParameterNames.USERNAME);
        String password = parameters.get(OAuth2ParameterNames.PASSWORD);
        if (!StringUtils.hasText(username) || !StringUtils.hasText(password)) {
            throw TokenErrors.invalidRequest("missing username or password");
        }

        //space separated (RFC 6749 §3.3)
        List<String> requested = Arrays.asList(
            StringUtils.tokenizeToStringArray(parameters.get(OAuth2ParameterNames.SCOPE), " ")
        );
        boolean withCredentials = requested.contains(TokenService.SCOPE_CREDENTIALS);
        boolean withRefresh = requested.contains(TokenService.SCOPE_OFFLINE_ACCESS);
        //interactive login: always with token management and mcp
        boolean withTokens = true;
        boolean withMcp = true;

        log.debug("password token request for {}", username);

        try {
            Authentication auth = verifier.authenticate(new UsernamePasswordAuthenticationToken(username, password));
            if (auth == null || !auth.isAuthenticated()) {
                throw TokenErrors.invalidGrant("invalid username or password");
            }

            //login: resolve the identity from the user record
            UserAuthentication user = authenticationManager.authenticate(auth);

            //interactive login
            UserAuthenticationHelper.publish(
                user,
                UserAuthenticationHelper.AUDIT_USER_LOGIN,
                "ok",
                new LinkedHashMap<>(),
                auditPublisher != null ? auditPublisher::publish : null
            );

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
        } catch (AuthenticationException e) {
            throw TokenErrors.invalidGrant("invalid username or password");
        }
    }

    @Override
    public AuthorizationGrantType type() {
        return PASSWORD;
    }
}
