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

package it.smartcommunitylabdhub.authorization.services;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import it.smartcommunitylabdhub.authorization.components.JWKSetKeyStore;
import it.smartcommunitylabdhub.authorization.exceptions.JwtTokenServiceException;
import it.smartcommunitylabdhub.authorization.model.PersonalAccessToken;
import it.smartcommunitylabdhub.authorization.model.RefreshToken;
import it.smartcommunitylabdhub.authorization.model.User;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.repositories.PersonalAccessTokenRepository;
import it.smartcommunitylabdhub.authorization.repositories.RefreshTokenRepository;
import it.smartcommunitylabdhub.authorization.repositories.UserRepository;
import it.smartcommunitylabdhub.authorization.utils.SecureKeyGenerator;
import it.smartcommunitylabdhub.authorization.utils.UserAuthenticationHelper;
import it.smartcommunitylabdhub.commons.audit.AuditEvent;
import it.smartcommunitylabdhub.commons.audit.AuditPublisher;
import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.constraints.NotNull;
import java.sql.SQLTimeoutException;
import java.time.Instant;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.keygen.StringKeyGenerator;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.oidc.StandardClaimNames;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionAuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

@Service
@Slf4j
//TODO extract an interface
public class JwtTokenService implements InitializingBean {

    public static final int DEFAULT_ACCESS_TOKEN_DURATION = 3600 * 8; //8 hours
    public static final int DEFAULT_REFRESH_TOKEN_DURATION = 3600 * 24 * 30; //30 days
    public static final int DEFAULT_PERSONAL_TOKEN_DURATION = 3600 * 24 * 365; //1 year

    public static final int DEFAULT_KEY_LENGTH = 54;

    public static final String CLAIM_AUTHORITIES = "authorities";

    //audit: every token generated or removed here, whoever asks
    public static final String AUDIT_TOKEN_ISSUE = "token.issue";
    public static final String AUDIT_TOKEN_REVOKE = "token.revoke";
    //token types (RFC 7009 short forms), personal access tokens are core's own
    public static final String TOKEN_TYPE_ACCESS = "access_token";
    public static final String TOKEN_TYPE_REFRESH = "refresh_token";
    public static final String TOKEN_TYPE_PAT = "pat";
    //grant of personal access tokens, core's own
    public static final String GRANT_TYPE_PAT = "pat";

    private AuditPublisher auditPublisher;

    @Autowired
    //TODO move to JDBC!
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PersonalAccessTokenRepository personalAccessTokenRepository;

    @Autowired
    private JWKSetKeyStore keyStore;

    @Value("${jwt.client-id}")
    private String clientId;

    private String audience;
    private String issuer;

    private int accessTokenDuration = DEFAULT_ACCESS_TOKEN_DURATION;
    private int refreshTokenDuration = DEFAULT_REFRESH_TOKEN_DURATION;
    private int personalTokenDuration = DEFAULT_PERSONAL_TOKEN_DURATION;

    //we need to keep the key along with singer/verifier
    private JWK jwk;
    private JWSSigner signer;
    private JWSVerifier verifier;

    private JwtDecoder decoder;

    private JwtAuthenticationConverter authenticationConverter;

    //keygen
    private StringKeyGenerator keyGenerator;

    @Autowired(required = false)
    public void setAuditPublisher(AuditPublisher auditPublisher) {
        this.auditPublisher = auditPublisher;
    }

    //owners of revoked tokens, by opaque id, when the revoker is not the owner
    private UserRepository userRepository;

    @Autowired(required = false)
    public void setUserRepository(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public JwtTokenService() {
        log.debug("create jwks service");
        this.keyGenerator = new SecureKeyGenerator(DEFAULT_KEY_LENGTH);
    }

    @Autowired
    public void setAccessTokenDuration(@Value("${jwt.access-token.duration}") Integer accessTokenDuration) {
        if (accessTokenDuration != null) {
            this.accessTokenDuration = accessTokenDuration.intValue();
        }
    }

    @Autowired
    public void setRefreshTokenDuration(@Value("${jwt.refresh-token.duration}") Integer refreshTokenDuration) {
        if (refreshTokenDuration != null) {
            this.refreshTokenDuration = refreshTokenDuration.intValue();
        }
    }

    @Autowired
    public void setPersonalTokenDuration(@Value("${jwt.personal-token.duration:}") Integer personalTokenDuration) {
        if (personalTokenDuration != null) {
            this.personalTokenDuration = personalTokenDuration;
        }
    }

    @Autowired
    public void setApplicationProperties(ApplicationProperties applicationProperties) {
        Assert.notNull(applicationProperties, "app properties are required");
        this.issuer = applicationProperties.getEndpoint();
        this.audience = applicationProperties.getName();
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        Assert.hasText(audience, "audience can not be null");
        Assert.hasText(issuer, "issuer can not be null");

        if (keyStore != null) {
            //build signer for the given keys
            this.jwk = keyStore.getJwk();

            if (jwk != null) {
                try {
                    this.verifier = buildVerifier(jwk);
                    this.signer = buildSigner(jwk);
                    this.decoder = buildJwtDecoder(jwk);
                    this.authenticationConverter = buildAuthoritiesConverter();
                } catch (JOSEException e) {
                    log.warn("Exception loading signer/verifier", e);
                }
            }
        }
    }

    /*
     * Export config
     */

    public int getAccessTokenDuration() {
        return accessTokenDuration;
    }

    public int getRefreshTokenDuration() {
        return refreshTokenDuration;
    }

    public int getPersonalTokenDuration() {
        return personalTokenDuration;
    }

    public String getIssuer() {
        return issuer;
    }

    public String getAudience() {
        return audience;
    }

    public JWK getJwk() {
        return jwk;
    }

    public String getExchangeAudience() {
        return audience + "/exchange";
    }

    public String getClientId() {
        return clientId;
    }

    public JWSVerifier getVerifier() {
        return verifier;
    }

    public JwtDecoder getDecoder() {
        return decoder;
    }

    public JwtAuthenticationConverter getAuthenticationConverter() {
        return authenticationConverter;
    }

    public OpaqueTokenIntrospector getPersonalAccessTokenIntrospector() {
        return new OpaqueTokenIntrospector() {
            @Override
            public OAuth2AuthenticatedPrincipal introspect(String token) {
                try {
                    // Find the token
                    PersonalAccessToken pat = personalAccessTokenRepository.consume(token);
                    if (pat == null) {
                        return null;
                    }

                    if (log.isTraceEnabled()) {
                        log.trace("token: {}", pat);
                    }

                    // Check expiration
                    if (pat.getExpiresAt().before(Date.from(Instant.now()))) {
                        throw new JwtTokenServiceException("Personal access token is expired");
                    }

                    //the token carries only the user: the identity is rebuilt from the user record
                    String user = pat.getUser();
                    if (!StringUtils.hasText(user)) {
                        throw new JwtTokenServiceException("Missing user for token");
                    }

                    log.debug("Personal access token successfully restored");

                    //map attributes
                    Instant now = Instant.now();

                    Map<String, Object> attributes = new HashMap<>();
                    attributes.put(OAuth2TokenIntrospectionClaimNames.SUB, user);
                    attributes.put("preferred_username", user);
                    attributes.put(OAuth2TokenIntrospectionClaimNames.CLIENT_ID, clientId);
                    attributes.put(OAuth2TokenIntrospectionClaimNames.AUD, audience);
                    attributes.put(OAuth2TokenIntrospectionClaimNames.ISS, issuer);
                    attributes.put(OAuth2TokenIntrospectionClaimNames.IAT, now);
                    attributes.put(OAuth2TokenIntrospectionClaimNames.EXP, now.plusSeconds(accessTokenDuration));
                    //scopes as a list, read back with getScopes()
                    attributes.put(
                        OAuth2TokenIntrospectionClaimNames.SCOPE,
                        pat.getScopes() != null ? List.copyOf(pat.getScopes()) : List.of()
                    );

                    //authorities are resolved by the identity builder
                    OAuth2IntrospectionAuthenticatedPrincipal principal = new OAuth2IntrospectionAuthenticatedPrincipal(
                        user,
                        attributes,
                        List.of(new SimpleGrantedAuthority("ROLE_USER"))
                    );

                    return principal;
                } catch (StoreException e) {
                    //a failure of the store, not a rejected token: keep the cause
                    log.debug("error introspecting personal access token", e);
                    throw new JwtTokenServiceException(e.getMessage(), e);
                } catch (JwtTokenServiceException e) {
                    log.debug("error introspecting personal access token", e);
                    throw e;
                }
            }
        };
    }

    public OpaqueTokenAuthenticationConverter getPersonalAccessTokenConverter() {
        return new OpaqueTokenAuthenticationConverter() {
            @Override
            public BearerTokenAuthentication convert(
                String introspectedToken,
                OAuth2AuthenticatedPrincipal authenticatedPrincipal
            ) {
                if (authenticatedPrincipal == null) {
                    return null;
                }

                Instant iat = authenticatedPrincipal.getAttribute(OAuth2TokenIntrospectionClaimNames.IAT);
                Instant exp = authenticatedPrincipal.getAttribute(OAuth2TokenIntrospectionClaimNames.EXP);
                OAuth2AccessToken accessToken = new OAuth2AccessToken(
                    OAuth2AccessToken.TokenType.BEARER,
                    introspectedToken,
                    iat,
                    exp
                );
                return new BearerTokenAuthentication(
                    authenticatedPrincipal,
                    accessToken,
                    authenticatedPrincipal.getAuthorities()
                );
            }
        };
    }

    /*
     * Access tokens
     */
    public String generateAccessTokenAsString(@NotNull UserAuthentication authentication)
        throws JwtTokenServiceException {
        // Serialize to compact form
        SignedJWT jwt = generateAccessToken(authentication);
        String jwtToken = jwt.serialize();

        if (log.isTraceEnabled()) {
            log.trace("Generated JWT token: {}", jwtToken);
        }

        return jwtToken;
    }

    public SignedJWT generateAccessToken(@NotNull UserAuthentication authentication) throws JwtTokenServiceException {
        return generateAccessToken(authentication, List.of(audience));
    }

    public SignedJWT generateAccessToken(@NotNull UserAuthentication authentication, List<String> audiences)
        throws JwtTokenServiceException {
        return generateAccessToken(authentication, audiences, accessTokenDuration);
    }

    public SignedJWT generateAccessToken(
        @NotNull UserAuthentication authentication,
        List<String> audiences,
        int duration
    ) throws JwtTokenServiceException {
        return generateAccessToken(authentication, audiences, duration, true);
    }

    /**
     * Access token without scopes: the scopes of the identity (from the caller's credential) are never copied
     */
    public SignedJWT generateAccessToken(
        @NotNull UserAuthentication authentication,
        List<String> audiences,
        int duration,
        boolean includeCredentials
    ) throws JwtTokenServiceException {
        return generateAccessToken(authentication, audiences, duration, includeCredentials, null);
    }

    /**
     * Access token with the given scopes, granted by the caller (a grant), in the `scope` claim
     */
    public SignedJWT generateAccessToken(
        @NotNull UserAuthentication authentication,
        List<String> audiences,
        int duration,
        boolean includeCredentials,
        @Nullable Collection<String> scopes
    ) throws JwtTokenServiceException {
        return generateAccessToken(authentication, audiences, duration, includeCredentials, scopes, null, null);
    }

    /**
     * Access token with the given scopes, for the given grant (OAuth `grant_type`, when known) and the token presented
     * to obtain it (`subject_token`, its id: ex. the refresh token of a refresh grant), both recorded in the audit
     */
    public SignedJWT generateAccessToken(
        @NotNull UserAuthentication authentication,
        List<String> audiences,
        int duration,
        boolean includeCredentials,
        @Nullable Collection<String> scopes,
        @Nullable String grantType,
        @Nullable String subjectToken
    ) throws JwtTokenServiceException {
        if (signer == null) {
            throw new UnsupportedOperationException("signer not available");
        }

        try {
            JWSAlgorithm jwsAlgorithm = JWSAlgorithm.parse(jwk.getAlgorithm().getName());

            Instant now = Instant.now();

            // build access token claims
            JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .subject(authentication.getName())
                .issuer(issuer)
                .issueTime(Date.from(now))
                .audience(audiences)
                .jwtID(keyGenerator.generateKey())
                .expirationTime(Date.from(now.plusSeconds(duration)));
            claims.claim(StandardClaimNames.PREFERRED_USERNAME, authentication.getUsername());

            //define authorities as claims: scopes of the identity are never authorities of the token
            List<String> authorities = authentication
                .getAuthorities()
                .stream()
                .map(GrantedAuthority::getAuthority)
                .filter(a -> a != null && !a.startsWith(UserAuthentication.SCOPE_PREFIX))
                .toList();

            claims.claim(CLAIM_AUTHORITIES, authorities);

            //granted scopes, space separated (RFC 9068)
            if (scopes != null && !scopes.isEmpty()) {
                claims.claim(OAuth2TokenIntrospectionClaimNames.SCOPE, String.join(" ", scopes));
            }

            //add client if set
            if (StringUtils.hasText(clientId)) {
                claims.claim("client_id", clientId);
            }

            if (includeCredentials) {
                //include any credential available
                //NOTE: we expect claims to NOT clash
                if (authentication.getCredentials() != null) {
                    authentication
                        .getCredentials()
                        .stream()
                        .filter(c -> c != null)
                        .map(c -> {
                            if (c instanceof CredentialsContainer) {
                                ((CredentialsContainer) c).eraseCredentials();
                            }
                            return c;
                        })
                        .flatMap(c -> c.toMap().entrySet().stream())
                        .forEach(c -> claims.claim(c.getKey(), c.getValue()));
                }
            }

            // build and sign
            JWTClaimsSet claimsSet = claims.build();
            JWSHeader header = new JWSHeader.Builder(jwsAlgorithm).keyID(jwk.getKeyID()).build();
            SignedJWT jwt = new SignedJWT(header, claimsSet);
            jwt.sign(signer);

            auditIssue(
                authentication,
                "ok",
                grantType,
                TOKEN_TYPE_ACCESS,
                claimsSet.getJWTID(),
                audiences,
                scopes,
                duration,
                subjectToken
            );
            return jwt;
        } catch (JOSEException e) {
            log.error("Error generating JWT token", e);
            auditIssue(
                authentication,
                "error: " + e.getClass().getSimpleName(),
                grantType,
                TOKEN_TYPE_ACCESS,
                null,
                audiences,
                scopes,
                duration,
                subjectToken
            );
            return null;
        }
    }

    /*
     * Refresh tokens
     */
    /**
     * Refresh token without stored scopes: refreshed with the requested ones, never token management
     */
    public String generateRefreshToken(@NotNull UserAuthentication authentication, @NotNull SignedJWT accessToken)
        throws JwtTokenServiceException {
        return generateRefreshToken(authentication, accessToken, null);
    }

    /**
     * Refresh token storing the scopes granted with the access token: refresh is capped at them
     */
    public String generateRefreshToken(
        @NotNull UserAuthentication authentication,
        @NotNull SignedJWT accessToken,
        @Nullable Collection<String> scopes
    ) throws JwtTokenServiceException {
        return generateRefreshToken(authentication, accessToken, scopes, null, null);
    }

    /**
     * Refresh token for the given grant and presented token (ids only), recorded in the audit
     */
    public String generateRefreshToken(
        @NotNull UserAuthentication authentication,
        @NotNull SignedJWT accessToken,
        @Nullable Collection<String> scopes,
        @Nullable String grantType,
        @Nullable String subjectToken
    ) throws JwtTokenServiceException {
        log.debug("generate refresh token for {}", authentication.getName());
        if (log.isTraceEnabled()) {
            log.trace("access token: {}", accessToken.serialize());
        }

        String id = UUID.randomUUID().toString();

        //refresh tokens are opaque
        String jti = keyGenerator.generateKey();
        Instant now = Instant.now();

        //fetch ip address if available
        String ipAddress = null;
        Object details = authentication.getDetails();
        if (details instanceof WebAuthenticationDetails) {
            ipAddress = ((WebAuthenticationDetails) details).getRemoteAddress();
        }

        //store only the user and the granted scopes: the identity is rebuilt from the user record
        try {
            log.debug("store refresh token for {} with id {}", authentication.getName(), jti);

            // store Refresh Token into db
            RefreshToken refreshToken = RefreshToken.builder()
                .id(id)
                .token(jti)
                .user(authentication.getName())
                .issuedAt(Date.from(now))
                .expiresAt(Date.from(now.plusSeconds(refreshTokenDuration)))
                .scopes(scopes != null ? new LinkedHashSet<>(scopes) : null)
                .ipAddress(ipAddress)
                .build();

            //save
            refreshTokenRepository.store(id, refreshToken);

            //the issuer is the only party a refresh token is presented to
            auditIssue(
                authentication,
                "ok",
                grantType,
                TOKEN_TYPE_REFRESH,
                id,
                List.of(issuer),
                scopes,
                refreshTokenDuration,
                subjectToken
            );
            return refreshToken.getToken();
        } catch (StoreException e) {
            auditIssue(
                authentication,
                "error: " + e.getClass().getSimpleName(),
                grantType,
                TOKEN_TYPE_REFRESH,
                id,
                List.of(issuer),
                scopes,
                refreshTokenDuration,
                subjectToken
            );
            throw new JwtTokenServiceException(e.getMessage());
        }
    }

    /**
     * Consume a refresh token. A token unknown, already used or expired is rejected with a
     * {@link JwtTokenServiceException}; a failure of the store carries its cause, see
     * {@link JwtTokenServiceException#isStoreFailure()}
     */
    @Transactional(dontRollbackOn = { PessimisticLockingFailureException.class, SQLTimeoutException.class })
    public @NotNull RefreshToken consume(String refreshToken) {
        // try {
        if (verifier == null) {
            throw new UnsupportedOperationException("verifier not available");
        }

        log.debug("consume refresh token: {}", refreshToken);

        try {
            // consume the token
            RefreshToken token = refreshTokenRepository.consume(refreshToken);
            if (token == null) {
                log.debug("refresh token does not exists: {} ", refreshToken);
                throw new JwtTokenServiceException("Refresh token does not exist");
            }

            if (log.isTraceEnabled()) {
                log.trace("token: {}", token);
            }

            // Check expiration
            if (token.getExpiresAt().before(Date.from(Instant.now()))) {
                throw new JwtTokenServiceException("Refresh token has expired");
            }

            //the token carries only the user: the identity is rebuilt from the user record
            String user = token.getUser();
            if (!StringUtils.hasText(user)) {
                throw new JwtTokenServiceException("Missing user for token");
            }

            log.debug("Refresh token successfully consumed and removed from repository");

            //erase token
            token.setToken(null);
            return token;
            // } catch (ParseException e) {
            //     throw new JwtTokenServiceException("error parsing token", e);
            // } catch (JOSEException e) {
            //     throw new JwtTokenServiceException("Error verifying JWT token", e);
            // }
        } catch (StoreException e) {
            //a failure of the store, not a rejected token: keep the cause
            throw new JwtTokenServiceException(e.getMessage(), e);
        }
    }

    public List<RefreshToken> findRefreshTokens(@NotNull String user) {
        log.debug("find all refresh tokens for {}", user);
        try {
            return refreshTokenRepository
                .findByUser(user)
                .stream()
                .map(t -> {
                    //erase token
                    t.setToken(null);
                    return t;
                })
                .toList();
        } catch (StoreException e) {
            throw new JwtTokenServiceException(e.getMessage());
        }
    }

    public void deleteRefreshToken(@NotNull String user, @NotNull String id) {
        log.debug("delete refresh token {} for {}", id, user);
        try {
            RefreshToken token = refreshTokenRepository.find(id);
            if (token == null) {
                //nothing to do
                return;
            }

            //check user matches
            if (!user.equals(token.getUser())) {
                throw new JwtTokenServiceException("Invalid user for refresh token");
            }

            //remove
            refreshTokenRepository.remove(id);
            auditRevoke(user, TOKEN_TYPE_REFRESH, id);
        } catch (StoreException e) {
            throw new JwtTokenServiceException(e.getMessage());
        }
    }

    public RefreshToken findRefreshToken(@NotNull String user, @NotNull String id) {
        log.debug("find refresh token {} for {}", id, user);
        try {
            RefreshToken token = refreshTokenRepository.find(id);
            if (token == null) {
                //nothing to do
                return null;
            }

            //check user matches
            if (!user.equals(token.getUser())) {
                throw new JwtTokenServiceException("Invalid user for refresh token");
            }

            //erase token
            token.setToken(null);

            return token;
        } catch (StoreException e) {
            throw new JwtTokenServiceException(e.getMessage());
        }
    }

    // public List<RefreshTokenEntity> findRefreshTokens(@NotNull String subject) {
    //     log.debug("find refresh tokens for {}", subject);
    //     return refreshTokenRepository.findBy(null, null)
    // }

    /*
     * Personal access tokens
     */
    public String generatePersonalAccessToken(
        @NotNull UserAuthentication authentication,
        @Nullable String name,
        @Nullable Set<String> scopes
    ) throws JwtTokenServiceException {
        log.debug("generate personal access token for {}", authentication.getName());

        String id = UUID.randomUUID().toString();
        if (!StringUtils.hasText(name)) {
            name = keyGenerator.generateKey();
        }

        //PAT tokens are opaque
        String jti = keyGenerator.generateKey();
        Instant now = Instant.now();
        Date expires = Date.from(now.plusSeconds(personalTokenDuration));

        //fetch ip address if available
        String ipAddress = null;
        Object details = authentication.getDetails();
        if (details instanceof WebAuthenticationDetails) {
            ipAddress = ((WebAuthenticationDetails) details).getRemoteAddress();
        }

        //store only the user: the identity is rebuilt from the user record
        try {
            log.debug("store personal access token for {} with id {}", authentication.getName(), jti);
            PersonalAccessToken personalAccessToken = PersonalAccessToken.builder()
                .id(id)
                .name(name)
                .token(jti)
                .user(authentication.getName())
                .issuedAt(Date.from(now))
                .expiresAt(expires)
                .scopes(scopes)
                .ipAddress(ipAddress)
                .build();

            //save
            personalAccessTokenRepository.store(id, personalAccessToken);

            //valid for core, as introspection reports it
            auditIssue(
                authentication,
                "ok",
                GRANT_TYPE_PAT,
                TOKEN_TYPE_PAT,
                id,
                List.of(audience),
                scopes,
                personalTokenDuration,
                null
            );
            return personalAccessToken.getToken();
        } catch (StoreException e) {
            auditIssue(
                authentication,
                "error: " + e.getClass().getSimpleName(),
                GRANT_TYPE_PAT,
                TOKEN_TYPE_PAT,
                id,
                List.of(audience),
                scopes,
                personalTokenDuration,
                null
            );
            throw new JwtTokenServiceException(e.getMessage());
        }
    }

    public List<PersonalAccessToken> findPersonalAccessTokens(@NotNull String user) {
        log.debug("find all personal access tokens for {}", user);
        try {
            return personalAccessTokenRepository
                .findByUser(user)
                .stream()
                .map(t -> {
                    //erase token
                    t.setToken(null);
                    return t;
                })
                .toList();
        } catch (StoreException e) {
            throw new JwtTokenServiceException(e.getMessage());
        }
    }

    public PersonalAccessToken findPersonalAccessToken(@NotNull String user, @NotNull String personalAccessToken) {
        log.debug("find personal access token {} for {}", personalAccessToken, user);
        try {
            PersonalAccessToken token = personalAccessTokenRepository.find(personalAccessToken);
            if (token == null) {
                //nothing to do
                return null;
            }

            //check user matches
            if (!user.equals(token.getUser())) {
                throw new JwtTokenServiceException("Invalid user for personal access token");
            }

            //erase token
            token.setToken(null);

            return token;
        } catch (StoreException e) {
            throw new JwtTokenServiceException(e.getMessage());
        }
    }

    public void deletePersonalAccessToken(@NotNull String user, @NotNull String personalAccessToken) {
        log.debug("delete personal access token {} for {}", personalAccessToken, user);
        try {
            PersonalAccessToken token = personalAccessTokenRepository.find(personalAccessToken);
            if (token == null) {
                //nothing to do
                return;
            }

            //check user matches
            if (!user.equals(token.getUser())) {
                throw new JwtTokenServiceException("Invalid user for personal access token");
            }

            //remove
            personalAccessTokenRepository.remove(personalAccessToken);
            auditRevoke(user, TOKEN_TYPE_PAT, personalAccessToken);
        } catch (StoreException e) {
            throw new JwtTokenServiceException(e.getMessage());
        }
    }

    /*
     * Audit: ids and grant metadata, never token values
     */
    private void auditIssue(
        UserAuthentication authentication,
        String result,
        @Nullable String grantType,
        String tokenType,
        @Nullable String id,
        @Nullable Collection<String> audiences,
        @Nullable Collection<String> scopes,
        int expiresIn,
        @Nullable String subjectToken
    ) {
        LinkedHashMap<String, Serializable> payload = new LinkedHashMap<>();
        if (grantType != null) {
            payload.put("grant_type", grantType);
        }
        payload.put("issued_token_type", tokenType);
        if (id != null) {
            payload.put("id", id);
        }
        payload.put("audience", audiences != null ? new ArrayList<>(audiences) : new ArrayList<>());
        payload.put("scope", scopes != null ? String.join(" ", scopes) : "");
        payload.put("expires_in", expiresIn);
        if (subjectToken != null) {
            payload.put("subject_token", subjectToken);
        }
        UserAuthenticationHelper.publish(
            authentication,
            AUDIT_TOKEN_ISSUE,
            result,
            payload,
            auditPublisher != null ? auditPublisher::publish : null
        );
    }

    private void auditRevoke(String user, String tokenType, String id) {
        if (auditPublisher == null) {
            return;
        }

        //under the identity asking: the owner of the token, or whoever revoked a token of another user. The target
        //is always the owner
        UserAuthentication current = UserAuthenticationHelper.getUserAuthentication();
        String owner = current != null && user.equals(current.getName()) ? current.getId() : null;
        if (owner == null && userRepository != null) {
            User stored = userRepository.find(user);
            owner = stored != null ? stored.getId() : null;
        }
        if (owner == null) {
            log.warn("token {} of {} revoked, owner has no record: not audited", id, user);
            return;
        }

        LinkedHashMap<String, Serializable> payload = new LinkedHashMap<>();
        payload.put("token_type_hint", tokenType);
        payload.put("id", id);
        AuditEvent<?, ?> event = UserAuthenticationHelper.event(owner, AUDIT_TOKEN_REVOKE, "ok", payload);
        if (event != null) {
            auditPublisher.publish(event);
        }
    }

    private JWSSigner buildSigner(@NotNull JWK jwk) throws JOSEException {
        if (jwk.getAlgorithm() == null) {
            log.warn("Unsupported key: " + jwk);
            throw new JOSEException("key algorithm invalid");
        }

        if (jwk instanceof RSAKey && jwk.isPrivate()) {
            // only add the signer if there's a private key
            return new RSASSASigner((RSAKey) jwk);
        } else if (jwk instanceof ECKey && jwk.isPrivate()) {
            // build EC signers & verifiers
            return new ECDSASigner((ECKey) jwk);
        } else if (jwk instanceof OctetSequenceKey) {
            // build HMAC signers & verifiers
            if (jwk.isPrivate()) {
                // technically redundant check because all HMAC keys are private
                return new MACSigner((OctetSequenceKey) jwk);
            }
        }

        log.warn("Unknown key type: " + jwk);
        return null;
    }

    private JWSVerifier buildVerifier(@NotNull JWK jwk) throws JOSEException {
        if (jwk.getAlgorithm() == null) {
            log.warn("Unsupported key: " + jwk);
            throw new JOSEException("key algorithm invalid");
        }

        if (jwk instanceof RSAKey) {
            return new RSASSAVerifier((RSAKey) jwk);
        } else if (jwk instanceof ECKey) {
            return new ECDSAVerifier((ECKey) jwk);
        } else if (jwk instanceof OctetSequenceKey) {
            return new MACVerifier((OctetSequenceKey) jwk);
        }

        log.warn("Unknown key type: " + jwk);
        return null;
    }

    public JwtDecoder buildJwtDecoder(@NotNull JWK jwk, OAuth2TokenValidator<Jwt>... validators) throws JOSEException {
        //we support only RSA keys
        if (!(jwk instanceof RSAKey)) {
            log.warn("Unsupported key type: " + jwk);
            throw new IllegalArgumentException("the provided key is not suitable for token authentication");
        }

        NimbusJwtDecoder jwtDecoder = NimbusJwtDecoder.withPublicKey(jwk.toRSAKey().toRSAPublicKey()).build();
        OAuth2TokenValidator<Jwt> withIssuer = JwtValidators.createDefaultWithIssuer(issuer);
        OAuth2TokenValidator<Jwt> audienceValidator = new JwtClaimValidator<List<String>>(
            JwtClaimNames.AUD,
            (aud -> aud != null && aud.contains(audience))
        );

        OAuth2TokenValidator<Jwt>[] jwtValidators =
            validators != null
                ? Stream.concat(Stream.of(withIssuer, audienceValidator), Stream.of(validators)).toArray(
                      OAuth2TokenValidator[]::new
                  )
                : new OAuth2TokenValidator[] { withIssuer, audienceValidator };

        OAuth2TokenValidator<Jwt> validator = new DelegatingOAuth2TokenValidator<>(jwtValidators);
        jwtDecoder.setJwtValidator(validator);

        return jwtDecoder;
    }

    private JwtAuthenticationConverter buildAuthoritiesConverter() {
        JwtAuthenticationConverter authConverter = new JwtAuthenticationConverter();
        authConverter.setPrincipalClaimName(JwtClaimNames.SUB);
        authConverter.setJwtGrantedAuthoritiesConverter((Jwt source) -> {
            if (source == null) return null;

            Set<GrantedAuthority> authorities = new HashSet<>();
            authorities.add(new SimpleGrantedAuthority("ROLE_USER"));

            List<String> roles = source.getClaimAsStringList(CLAIM_AUTHORITIES);
            if (roles != null) {
                roles.forEach(r -> {
                    //use as is
                    authorities.add(new SimpleGrantedAuthority(r));
                });
            }

            return authorities;
        });

        return authConverter;
    }
}
