/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.authorization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import it.smartcommunitylabdhub.authorization.UserAuthenticationManager;
import it.smartcommunitylabdhub.authorization.components.JWKSetKeyStore;
import it.smartcommunitylabdhub.authorization.controllers.TokenEndpoint;
import it.smartcommunitylabdhub.authorization.grants.AuthorizationCodeGranter;
import it.smartcommunitylabdhub.authorization.grants.ClientCredentialsGranter;
import it.smartcommunitylabdhub.authorization.grants.PasswordGranter;
import it.smartcommunitylabdhub.authorization.grants.RefreshTokenGranter;
import it.smartcommunitylabdhub.authorization.grants.TokenExchangeGranter;
import it.smartcommunitylabdhub.authorization.grants.TokenGranter;
import it.smartcommunitylabdhub.authorization.model.AuthorizationRequest;
import it.smartcommunitylabdhub.authorization.model.TokenResponse;
import it.smartcommunitylabdhub.authorization.model.User;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.repositories.AuthorizationRequestStore;
import it.smartcommunitylabdhub.authorization.repositories.PersonalAccessTokenRepository;
import it.smartcommunitylabdhub.authorization.repositories.RefreshTokenRepository;
import it.smartcommunitylabdhub.authorization.repositories.UserRepository;
import it.smartcommunitylabdhub.authorization.services.AuthorizableAwareEntityService;
import it.smartcommunitylabdhub.authorization.services.CredentialsProvider;
import it.smartcommunitylabdhub.authorization.services.CredentialsServiceImpl;
import it.smartcommunitylabdhub.authorization.services.JwtTokenService;
import it.smartcommunitylabdhub.commons.config.ApplicationProperties;
import it.smartcommunitylabdhub.commons.config.SecurityProperties;
import it.smartcommunitylabdhub.commons.infrastructure.Credentials;
import it.smartcommunitylabdhub.projects.Project;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.context.MessageSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.authentication.OpaqueTokenAuthenticationProvider;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Every grant of the core token server, driven through the token endpoint with real token services and stores
 * (in memory database) and a local upstream identity provider for the token exchange.
 */
class TokenGrantsTest {

    private static final String ISSUER = "http://localhost:8080";
    private static final String CLIENT_ID = "dhcore-client";
    private static final String CLIENT_SECRET = "dhcore-secret";
    private static final String BASIC_USER = "admin";
    private static final String BASIC_PASSWORD = "secret";
    private static final String UPSTREAM_AUDIENCE = "dhcore-upstream";
    private static final String REDIRECT_URI = "http://localhost:3000/callback";

    private static final String TOKEN_EXCHANGE = "urn:ietf:params:oauth:grant-type:token-exchange";
    private static final String ACCESS_TOKEN_TYPE = TokenExchangeGranter.ACCESS_TOKEN_TYPE;
    private static final String PAT_TYPE = TokenExchangeGranter.PAT_TYPE;

    //upstream identity provider: discovery and keys on a local server
    private static HttpServer upstream;
    private static String upstreamIssuer;
    private static RSAKey upstreamKey;

    private UserRepository userRepository;
    private JwtTokenService jwtTokenService;
    private CredentialsServiceImpl tokenService;
    private UserAuthenticationManager apiManager;
    private UserAuthenticationManager loginManager;
    private AuthorizationRequestStore requestStore;
    private TokenEndpoint endpoint;

    //credentials derived from the upstream attributes
    record RoleCredentials(String role) implements Credentials {
        @Override
        public String toJson() {
            return "{\"db_role\":\"" + role + "\"}";
        }

        @Override
        public Map<String, String> toMap() {
            return Map.of("db_role", role);
        }
    }

    static class RoleProvider implements CredentialsProvider<RoleCredentials> {

        @Override
        public Credentials process(UserAuthentication auth) {
            //changes made while processing are stored only at login
            auth.setAttribute("test", "processed", "yes");
            return get(auth);
        }

        @Override
        public RoleCredentials get(UserAuthentication auth) {
            Object role = auth.getAttribute(UserAuthentication.UPSTREAM_NAMESPACE, "db_role");
            return role instanceof String r ? new RoleCredentials(r) : null;
        }
    }

    @BeforeAll
    static void startUpstream() throws Exception {
        upstreamKey = new RSAKeyGenerator(2048).keyID("upstream").algorithm(JWSAlgorithm.RS256).generate();

        upstream = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        upstreamIssuer = "http://localhost:" + upstream.getAddress().getPort();

        String discovery = "{\"issuer\":\"" + upstreamIssuer + "\",\"jwks_uri\":\"" + upstreamIssuer + "/jwks\"}";
        String jwks = new JWKSet(upstreamKey.toPublicJWK()).toString();

        upstream.createContext("/.well-known/openid-configuration", exchange -> respond(exchange, discovery));
        upstream.createContext("/jwks", exchange -> respond(exchange, jwks));
        upstream.start();
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @AfterAll
    static void stopUpstream() {
        if (upstream != null) {
            upstream.stop(0);
        }
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        //stores
        DataSource dataSource = new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1",
            "sa",
            ""
        );
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute(
            "CREATE TABLE refresh_tokens (id VARCHAR(255) NOT NULL PRIMARY KEY, _user VARCHAR(255), " +
                "issued_at TIMESTAMP, expires_at TIMESTAMP, token VARCHAR(255) NOT NULL UNIQUE, scope VARCHAR(255), " +
                "ip_addr VARCHAR(255))"
        );
        jdbc.execute(
            "CREATE TABLE personal_access_tokens (id VARCHAR(255) NOT NULL PRIMARY KEY, name VARCHAR(255), " +
                "_user VARCHAR(255), issued_at TIMESTAMP, expires_at TIMESTAMP, token VARCHAR(255) NOT NULL UNIQUE, " +
                "scope VARCHAR(255), ip_addr VARCHAR(255))"
        );

        //users table created by the repository itself
        userRepository = spy(new UserRepository(dataSource, new DataSourceTransactionManager(dataSource)));

        //configuration
        ApplicationProperties applicationProperties = mock(ApplicationProperties.class);
        when(applicationProperties.getEndpoint()).thenReturn(ISSUER);
        when(applicationProperties.getName()).thenReturn("dhcore");

        SecurityProperties securityProperties = new SecurityProperties();
        SecurityProperties.BasicAuthenticationProperties basic = new SecurityProperties.BasicAuthenticationProperties();
        basic.setUsername(BASIC_USER);
        basic.setPassword(BASIC_PASSWORD);
        securityProperties.setBasic(basic);
        SecurityProperties.JwtAuthenticationProperties jwt = new SecurityProperties.JwtAuthenticationProperties();
        jwt.setIssuerUri(upstreamIssuer);
        jwt.setAudience(UPSTREAM_AUDIENCE);
        jwt.setClaim("groups");
        jwt.setUsername("preferred_username");
        securityProperties.setJwt(jwt);

        //token service
        jwtTokenService = new JwtTokenService();
        ReflectionTestUtils.setField(jwtTokenService, "refreshTokenRepository", new RefreshTokenRepository(dataSource));
        ReflectionTestUtils.setField(
            jwtTokenService,
            "personalAccessTokenRepository",
            new PersonalAccessTokenRepository(dataSource)
        );
        ReflectionTestUtils.setField(jwtTokenService, "keyStore", new JWKSetKeyStore());
        ReflectionTestUtils.setField(jwtTokenService, "clientId", CLIENT_ID);
        jwtTokenService.setApplicationProperties(applicationProperties);
        jwtTokenService.afterPropertiesSet();

        RoleProvider roleProvider = new RoleProvider();
        tokenService = new CredentialsServiceImpl(List.of(roleProvider));
        tokenService.setJwtTokenService(jwtTokenService);

        //identity builder
        AuthorizableAwareEntityService<Project> projectAuthHelper = mock(AuthorizableAwareEntityService.class);

        UserAuthenticationManagerBuilderImpl builder = new UserAuthenticationManagerBuilderImpl();
        builder.setEventPublisher(mock(AuthenticationEventPublisher.class));
        builder.setMessageSource(mock(MessageSource.class));
        builder.setCredentialsProviders(List.of(roleProvider));
        builder.setProjectAuthHelper(projectAuthHelper);
        builder.setUserRepository(userRepository);
        builder.setApplicationProperties(applicationProperties);
        builder.setSecurityProperties(securityProperties);

        //API: core access tokens and personal access tokens
        JwtAuthenticationProvider coreJwtProvider = new JwtAuthenticationProvider(jwtTokenService.getDecoder());
        coreJwtProvider.setJwtAuthenticationConverter(jwtTokenService.getAuthenticationConverter());
        OpaqueTokenAuthenticationProvider patProvider = new OpaqueTokenAuthenticationProvider(
            jwtTokenService.getPersonalAccessTokenIntrospector()
        );
        patProvider.setAuthenticationConverter(jwtTokenService.getPersonalAccessTokenConverter());
        apiManager = builder.build(coreJwtProvider, patProvider);
        loginManager = builder.build(new it.smartcommunitylabdhub.authorization.providers.NoOpAuthenticationProvider());

        //grants
        ClientCredentialsGranter clientCredentials = new ClientCredentialsGranter(tokenService);
        clientCredentials.setClientId(CLIENT_ID);
        clientCredentials.setClientSecret(CLIENT_SECRET);
        clientCredentials.setAuthenticationManagerBuilder(builder);

        RefreshTokenGranter refresh = new RefreshTokenGranter(tokenService, jwtTokenService);
        refresh.setClientId(CLIENT_ID);
        refresh.setAuthenticationManagerBuilder(builder);

        PasswordGranter password = new PasswordGranter(tokenService);
        password.setClientId(CLIENT_ID);
        password.setSecurityProperties(securityProperties);
        password.setAuthenticationManagerBuilder(builder);
        password.afterPropertiesSet();

        requestStore = new AuthorizationRequestStore();
        AuthorizationCodeGranter authorizationCode = new AuthorizationCodeGranter(tokenService);
        authorizationCode.setClientId(CLIENT_ID);
        authorizationCode.setClientSecret(CLIENT_SECRET);
        authorizationCode.setRequestStore(requestStore);

        TokenExchangeGranter exchange = new TokenExchangeGranter(tokenService);
        exchange.setClientId(CLIENT_ID);
        exchange.setSecurityProperties(securityProperties);
        exchange.setAuthenticationManagerBuilder(builder);
        exchange.setJwtTokenService(jwtTokenService);
        exchange.afterPropertiesSet();

        List<TokenGranter> granters = List.of(clientCredentials, refresh, password, authorizationCode, exchange);

        endpoint = new TokenEndpoint();
        ReflectionTestUtils.setField(endpoint, "clientId", CLIENT_ID);
        ReflectionTestUtils.setField(endpoint, "clientSecret", CLIENT_SECRET);
        ReflectionTestUtils.setField(endpoint, "securityProperties", securityProperties);
        ReflectionTestUtils.setField(endpoint, "granters", granters);
    }

    /*
     * password
     */

    @Test
    void passwordGrantLogsInAndIssuesTokens() {
        Tokens response = passwordLogin("openid offline_access");

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNotBlank();
        assertThat(response.clientId()).isEqualTo(CLIENT_ID);
        //interactive login: refresh as requested, always token management and mcp, openid profile always
        assertThat(response.scope()).isEqualTo("openid profile offline_access tokens mcp");

        //login: user record created, processed attributes stored
        User stored = userRepository.find(BASIC_USER);
        assertThat(stored).isNotNull();
        assertThat(stored.getAttributes()).containsEntry("test", Map.of("processed", "yes"));

        //the access token authenticates on the API as a build: nothing stored
        clearInvocations(userRepository);
        UserAuthentication user = api(response.accessToken());
        assertThat(user.getName()).isEqualTo(BASIC_USER);
        assertThat(authorities(user)).contains("ROLE_USER");
        //no api scope on the token: the full api
        assertThat(user.getScopes()).containsExactlyInAnyOrder(
            "openid",
            "profile",
            "offline_access",
            "tokens",
            "mcp",
            "api"
        );
        verify(userRepository, never()).merge(anyString(), any());
    }

    @Test
    void passwordGrantWithoutOfflineAccessHasNoRefreshToken() {
        Tokens response = passwordLogin("openid");

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNull();
    }

    @Test
    void passwordGrantRefusesWrongPassword() {
        Map<String, String> params = Map.of(
            "grant_type",
            "password",
            "client_id",
            CLIENT_ID,
            "username",
            BASIC_USER,
            "password",
            "wrong"
        );

        assertTokenError(OAuth2ErrorCodes.INVALID_GRANT, () -> token(params, publicClient()));
        assertThat(userRepository.find(BASIC_USER)).isNull();
    }

    @Test
    void passwordGrantRefusesWrongClient() {
        Map<String, String> params = Map.of(
            "grant_type",
            "password",
            "client_id",
            "other",
            "username",
            BASIC_USER,
            "password",
            BASIC_PASSWORD
        );

        assertTokenError(OAuth2ErrorCodes.INVALID_CLIENT, () -> token(params, publicClient()));
    }

    /*
     * client credentials
     */

    @Test
    void clientCredentialsUseTheRolesAssignedToTheClient() {
        userRepository.setRoles(CLIENT_ID, new String[] { "ROLE_ADMIN" });

        Tokens response = token(
            Map.of("grant_type", "client_credentials", "client_id", CLIENT_ID, "client_secret", CLIENT_SECRET),
            publicClient()
        );

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNull();

        UserAuthentication user = api(response.accessToken());
        assertThat(user.getName()).isEqualTo(CLIENT_ID);
        assertThat(authorities(user)).contains("ROLE_USER", "ROLE_ADMIN");
        assertThat(user.getScopes()).doesNotContain("tokens");
    }

    @Test
    void clientCredentialsWithBasicClientAuthentication() {
        Tokens response = token(Map.of("grant_type", "client_credentials"), basicClient());

        assertThat(response.accessToken()).isNotBlank();
        assertThat(api(response.accessToken()).getName()).isEqualTo(CLIENT_ID);
    }

    @Test
    void clientCredentialsRefuseWrongSecret() {
        Map<String, String> params = Map.of(
            "grant_type",
            "client_credentials",
            "client_id",
            CLIENT_ID,
            "client_secret",
            "wrong"
        );

        assertThrows(InsufficientAuthenticationException.class, () -> token(params, publicClient()));
    }

    /*
     * refresh token
     */

    @Test
    void refreshTokenRebuildsTheIdentityAndIsSingleUse() {
        Tokens first = passwordLogin("openid offline_access");

        //roles assigned after the first login are picked up at refresh, never as scopes
        userRepository.setRoles(BASIC_USER, new String[] { "ops", "SCOPE_credentials" });

        Map<String, String> params = Map.of(
            "grant_type",
            "refresh_token",
            "client_id",
            CLIENT_ID,
            "refresh_token",
            first.refreshToken()
        );
        Tokens second = token(params, publicClient());

        assertThat(second.accessToken()).isNotBlank();
        assertThat(second.refreshToken()).isNotBlank().isNotEqualTo(first.refreshToken());

        UserAuthentication user = api(second.accessToken());
        assertThat(user.getName()).isEqualTo(BASIC_USER);
        assertThat(authorities(user)).contains("ROLE_USER", "ops");
        //no scope requested: all the stored ones, the full api
        assertThat(user.getScopes()).containsExactlyInAnyOrder(
            "openid",
            "profile",
            "offline_access",
            "tokens",
            "mcp",
            "api"
        );

        //consumed
        assertTokenError(OAuth2ErrorCodes.INVALID_GRANT, () -> token(params, publicClient()));
    }

    @Test
    void refreshTokenRefusesWrongClient() {
        Tokens first = passwordLogin("openid offline_access");

        Map<String, String> params = Map.of(
            "grant_type",
            "refresh_token",
            "client_id",
            "other",
            "refresh_token",
            first.refreshToken()
        );

        assertTokenError(OAuth2ErrorCodes.INVALID_CLIENT, () -> token(params, publicClient()));
    }

    /*
     * authorization code
     */

    @Test
    void authorizationCodeWithPkceIssuesTokensOnce() throws Exception {
        String verifier = "a-long-enough-code-verifier-for-the-pkce-check";
        authorize("dave", "code1", s256(verifier), "openid offline_access");

        Map<String, String> params = Map.of(
            "grant_type",
            "authorization_code",
            "client_id",
            CLIENT_ID,
            "code",
            "code1",
            "redirect_uri",
            REDIRECT_URI,
            "code_verifier",
            verifier
        );
        Tokens response = token(params, publicClient());

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNotBlank();
        assertThat(api(response.accessToken()).getName()).isEqualTo("dave");

        //code consumed
        assertTokenError(OAuth2ErrorCodes.INVALID_GRANT, () -> token(params, publicClient()));
    }

    @Test
    void authorizationCodeRefusesWrongVerifier() throws Exception {
        authorize("dave", "code2", s256("the-right-code-verifier-for-this-request"), "openid");

        Map<String, String> params = Map.of(
            "grant_type",
            "authorization_code",
            "client_id",
            CLIENT_ID,
            "code",
            "code2",
            "redirect_uri",
            REDIRECT_URI,
            "code_verifier",
            "a-wrong-code-verifier-for-this-request"
        );

        assertTokenError(OAuth2ErrorCodes.INVALID_GRANT, () -> token(params, publicClient()));
    }

    @Test
    void authorizationCodeRefusesPublicClientWithoutPkceOrSecret() throws Exception {
        authorize("dave", "code3", null, "openid");

        Map<String, String> params = Map.of(
            "grant_type",
            "authorization_code",
            "client_id",
            CLIENT_ID,
            "code",
            "code3",
            "redirect_uri",
            REDIRECT_URI
        );

        assertThrows(InsufficientAuthenticationException.class, () -> token(params, publicClient()));
    }

    /*
     * token exchange
     */

    @Test
    void tokenExchangeUpstreamForAccessLogsIn() throws Exception {
        String subject = upstreamToken("erin", UPSTREAM_AUDIENCE, List.of("ROLE_ADMIN", "p1"));

        Tokens response = token(
            exchangeParams(subject, ACCESS_TOKEN_TYPE, ACCESS_TOKEN_TYPE, "openid credentials"),
            publicClient()
        );

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.issuedTokenType()).isEqualTo(ACCESS_TOKEN_TYPE);
        assertThat(response.refreshToken()).isNull();

        //credentials derived from the upstream attributes
        assertThat(response.raw()).containsEntry("db_role", "reader");

        //login: upstream claims stored as is under the upstream namespace
        User stored = userRepository.find("erin");
        assertThat(stored).isNotNull();
        assertThat(stored.getAttributes().get(UserAuthentication.UPSTREAM_NAMESPACE))
            .containsEntry("preferred_username", "erin")
            .containsEntry("db_role", "reader")
            .containsEntry("groups", List.of("ROLE_ADMIN", "p1"));
        assertThat(stored.getAttributes()).containsEntry("test", Map.of("processed", "yes"));

        //upstream roles mapped, assigned roles untouched
        assertThat(stored.getRoles()).isNullOrEmpty();
        UserAuthentication user = api(response.accessToken());
        assertThat(user.getName()).isEqualTo("erin");
        assertThat(authorities(user)).contains("ROLE_USER", "ROLE_ADMIN", "p1:ROLE_USER");
        assertThat(user.getScopes()).containsExactlyInAnyOrder("openid", "profile", "credentials", "api", "mcp");
    }

    @Test
    void tokenExchangeUpstreamWithOfflineAccessIssuesRefresh() throws Exception {
        String subject = upstreamToken("erin", UPSTREAM_AUDIENCE, List.of());

        Tokens response = token(
            exchangeParams(subject, ACCESS_TOKEN_TYPE, ACCESS_TOKEN_TYPE, "openid offline_access"),
            publicClient()
        );

        assertThat(response.refreshToken()).isNotBlank();
    }

    @Test
    void tokenExchangeRefusesUpstreamTokenForAnotherAudience() throws Exception {
        String subject = upstreamToken("erin", "someone-else", List.of());

        Map<String, String> params = exchangeParams(subject, ACCESS_TOKEN_TYPE, ACCESS_TOKEN_TYPE, "openid");

        assertTokenError(OAuth2ErrorCodes.INVALID_REQUEST, () -> token(params, publicClient()));
        assertThat(userRepository.find("erin")).isNull();
    }

    @Test
    void tokenExchangeRefusesUpstreamTokenForPat() throws Exception {
        String subject = upstreamToken("erin", UPSTREAM_AUDIENCE, List.of());

        Map<String, String> params = exchangeParams(subject, ACCESS_TOKEN_TYPE, PAT_TYPE, "openid");

        assertTokenError(OAuth2ErrorCodes.INVALID_REQUEST, () -> token(params, publicClient()));
    }

    @Test
    void tokenExchangePatForAccessHasNoRefresh() {
        UserAuthentication frank = loginManager.login("frank");
        String pat = tokens(tokenService.generatePersonalAccessToken(frank, List.of("openid"))).accessToken();

        //used directly: the stored scopes, the full api and mcp (defaults at the boundary)
        assertThat(api(pat).getScopes()).containsExactlyInAnyOrder("openid", "api", "mcp");

        Tokens response = token(
            exchangeParams(pat, PAT_TYPE, ACCESS_TOKEN_TYPE, "openid credentials offline_access tokens"),
            publicClient()
        );

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.issuedTokenType()).isEqualTo(ACCESS_TOKEN_TYPE);
        assertThat(response.refreshToken()).isNull();
        //never wider than the stored scopes: no credentials, no refresh, no token management
        assertThat(response.scope()).isEqualTo("openid profile");
        assertThat(api(response.accessToken()).getName()).isEqualTo("frank");
        assertThat(api(response.accessToken()).getScopes()).containsExactlyInAnyOrder(
            "openid",
            "profile",
            "api",
            "mcp"
        );
    }

    @Test
    void tokenExchangeNeverIssuesPat() throws Exception {
        //personal access tokens are created via API, never derived: not even from a login via authorization code
        String verifier = "a-long-enough-code-verifier-for-the-pkce-check";
        authorize("dave", "code4", s256(verifier), "openid");
        Tokens login = token(
            Map.of(
                "grant_type",
                "authorization_code",
                "client_id",
                CLIENT_ID,
                "code",
                "code4",
                "redirect_uri",
                REDIRECT_URI,
                "code_verifier",
                verifier
            ),
            publicClient()
        );

        Map<String, String> params = exchangeParams(login.accessToken(), ACCESS_TOKEN_TYPE, PAT_TYPE, "openid");

        assertTokenError(OAuth2ErrorCodes.INVALID_REQUEST, () -> token(params, publicClient()));
        assertThat(jwtTokenService.findPersonalAccessTokens("dave")).isEmpty();
    }

    @Test
    void tokenExchangeRefusesCoreTokenForAccess() {
        Tokens login = passwordLogin("openid");

        Map<String, String> params = exchangeParams(
            login.accessToken(),
            ACCESS_TOKEN_TYPE,
            ACCESS_TOKEN_TYPE,
            "openid"
        );

        assertTokenError(OAuth2ErrorCodes.INVALID_REQUEST, () -> token(params, publicClient()));
    }

    /*
     * Helpers
     */

    //responses as clients receive them
    record Tokens(Map<String, Object> raw) {
        String accessToken() {
            return (String) raw.get("access_token");
        }

        String refreshToken() {
            return (String) raw.get("refresh_token");
        }

        String clientId() {
            return (String) raw.get("client_id");
        }

        String issuedTokenType() {
            return (String) raw.get("issued_token_type");
        }

        String scope() {
            return (String) raw.get("scope");
        }
    }

    @SuppressWarnings("unchecked")
    private static Tokens tokens(TokenResponse response) {
        return new Tokens(new ObjectMapper().convertValue(response, Map.class));
    }

    //token endpoint error (RFC 6749 §5.2) with the given code
    private static void assertTokenError(String code, Executable call) {
        OAuth2AuthenticationException e = assertThrows(OAuth2AuthenticationException.class, call);
        assertThat(e.getError().getErrorCode()).isEqualTo(code);
    }

    private Tokens token(Map<String, String> parameters, Authentication client) {
        return tokens(endpoint.token(new HashMap<>(parameters), new SecurityContextImpl(client)));
    }

    private Tokens passwordLogin(String scope) {
        return token(
            Map.of(
                "grant_type",
                "password",
                "client_id",
                CLIENT_ID,
                "username",
                BASIC_USER,
                "password",
                BASIC_PASSWORD,
                "scope",
                scope
            ),
            publicClient()
        );
    }

    private Map<String, String> exchangeParams(String subject, String subjectType, String requestedType, String scope) {
        return Map.of(
            "grant_type",
            TOKEN_EXCHANGE,
            "client_id",
            CLIENT_ID,
            "subject_token",
            subject,
            "subject_token_type",
            subjectType,
            "requested_token_type",
            requestedType,
            "scope",
            scope
        );
    }

    private void authorize(String username, String code, String challenge, String scope) {
        //as the authorization endpoint does after the user login
        UserAuthentication user = loginManager.login(username);
        AuthorizationRequest request = AuthorizationRequest.builder()
            .clientId(CLIENT_ID)
            .redirectUri(REDIRECT_URI)
            .code(code)
            .codeChallenge(challenge)
            .codeChallengeMethod(challenge != null ? "S256" : null)
            .scope(scope)
            .username(username)
            .issuedTime(new Date())
            .build();
        requestStore.store(request, user);
    }

    private UserAuthentication api(String token) {
        return apiManager.authenticate(new BearerTokenAuthenticationToken(token));
    }

    private static Authentication publicClient() {
        return new AnonymousAuthenticationToken(
            "key",
            "anonymousUser",
            AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")
        );
    }

    private static Authentication basicClient() {
        return UsernamePasswordAuthenticationToken.authenticated(
            CLIENT_ID,
            null,
            AuthorityUtils.createAuthorityList("ROLE_USER")
        );
    }

    private static Set<String> authorities(Authentication auth) {
        return auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }

    private static String s256(String verifier) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    private static String upstreamToken(String username, String audience, List<String> groups) throws JOSEException {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
            .issuer(upstreamIssuer)
            .subject(UUID.randomUUID().toString())
            .audience(audience)
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plusSeconds(300)))
            .claim("preferred_username", username)
            .claim("groups", groups)
            .claim("db_role", "reader")
            .build();

        SignedJWT jwt = new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(upstreamKey.getKeyID()).build(),
            claims
        );
        jwt.sign(new RSASSASigner(upstreamKey));
        return jwt.serialize();
    }
}
