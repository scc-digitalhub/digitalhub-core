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

package it.smartcommunitylabdhub.core.authorization;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import it.smartcommunitylabdhub.authorization.UserAuthenticationManager;
import it.smartcommunitylabdhub.authorization.model.User;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.repositories.UserRepository;
import it.smartcommunitylabdhub.authorization.services.AuthorizableAwareEntityService;
import it.smartcommunitylabdhub.authorization.services.CredentialsProvider;
import it.smartcommunitylabdhub.authorization.services.TokenService;
import it.smartcommunitylabdhub.authorization.utils.OpaqueIdGenerator;
import it.smartcommunitylabdhub.authorization.utils.ScopeUtils;
import it.smartcommunitylabdhub.authorization.utils.UserAuthenticationHelper;
import it.smartcommunitylabdhub.commons.audit.AuditPublisher;
import it.smartcommunitylabdhub.commons.infrastructure.Credentials;
import it.smartcommunitylabdhub.projects.Project;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.keygen.StringKeyGenerator;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionAuthenticatedPrincipal;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * Authentication to core and core identity builder.
 *
 * Verified credentials resolve to a {@link UserAuthentication} built from the user record: roles assigned to the user
 * plus the roles mapped from the upstream claims, project authorities (always recomputed), attributes, credentials
 * from the providers. Core access tokens only build the identity, any other credential is a login: upstream claims
 * are copied as they are under the "oidc" namespace and the attribute changes are stored.
 *
 * The identity carries the opaque id of the user record. A user with no record yet (first login) gets a new id, which
 * the login stores with the record.
 */
@Slf4j
public class UserAuthenticationManagerImpl extends ProviderManager implements UserAuthenticationManager {

    public static final String UPSTREAM_NAMESPACE = UserAuthentication.UPSTREAM_NAMESPACE;
    public static final String ROLE_USER = "ROLE_USER";
    public static final String ROLE_ADMIN = "ROLE_ADMIN";

    private static final TypeReference<Map<String, Object>> CLAIMS_TYPE = new TypeReference<>() {};
    private static final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private List<CredentialsProvider<?>> providers = Collections.emptyList();
    private AuthorizableAwareEntityService<Project> projectAuthHelper;
    private UserRepository userRepository;
    private AuditPublisher auditPublisher;
    private StringKeyGenerator idGenerator = new OpaqueIdGenerator();

    //core tokens issuer
    private String issuer;

    //upstream claims holding roles
    private Set<String> rolesClaims = Collections.emptySet();

    public UserAuthenticationManagerImpl(AuthenticationProvider... providers) {
        this(Arrays.asList(providers));
    }

    public UserAuthenticationManagerImpl(List<AuthenticationProvider> providers) {
        super(providers, null);
    }

    public void setProviders(List<CredentialsProvider<?>> providers) {
        if (providers != null) {
            this.providers = providers;
        }
    }

    public void setProjectAuthHelper(AuthorizableAwareEntityService<Project> projectAuthHelper) {
        this.projectAuthHelper = projectAuthHelper;
    }

    public void setUserRepository(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public void setAuditPublisher(AuditPublisher auditPublisher) {
        this.auditPublisher = auditPublisher;
    }

    public void setIdGenerator(StringKeyGenerator idGenerator) {
        Assert.notNull(idGenerator, "id generator can not be null");
        this.idGenerator = idGenerator;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public void setRolesClaims(Collection<String> rolesClaims) {
        this.rolesClaims =
            rolesClaims != null
                ? rolesClaims.stream().filter(StringUtils::hasText).collect(Collectors.toUnmodifiableSet())
                : Collections.emptySet();
    }

    /*
     * Boundary
     */

    @Override
    public UserAuthentication authenticate(Authentication authentication) throws AuthenticationException {
        //let providers verify the credential
        Authentication auth = super.authenticate(authentication);

        if (auth instanceof UserAuthentication user) {
            return user;
        }

        if (auth == null || !auth.isAuthenticated() || !StringUtils.hasText(auth.getName())) {
            throw new AuthenticationServiceException("invalid auth");
        }

        //scopes come only from the verified credential: core tokens carry the granted ones, personal access tokens
        //the stored ones (never the tokens scope), anything else none; a scope is kept when its base is supported
        //(`api:read`, `project:foo`)
        String username = auth.getName();
        UserAuthentication user;
        if (auth instanceof JwtAuthenticationToken jwt) {
            if (isCoreToken(jwt)) {
                //space separated (RFC 9068), only supported ones
                String scope = jwt.getToken().getClaimAsString(OAuth2TokenIntrospectionClaimNames.SCOPE);
                Set<String> scopes = new LinkedHashSet<>(Arrays.asList(StringUtils.tokenizeToStringArray(scope, " ")));
                scopes.removeIf(s -> !TokenService.SUPPORTED_SCOPES.contains(ScopeUtils.base(s)));
                user = build(username, scopes);
                user.setFlow(UserAuthentication.FLOW_TOKEN);
            } else {
                //upstream tokens are verified only for the exchange
                user = login(username, jwt.getToken().getClaims(), Set.of(), UserAuthentication.FLOW_EXCHANGE);
            }
        } else if (auth instanceof OAuth2AuthenticationToken oauth) {
            user = login(username, oauth.getPrincipal().getAttributes(), Set.of(), UserAuthentication.FLOW_OIDC);
        } else if (
            auth instanceof BearerTokenAuthentication pat &&
            pat.getPrincipal() instanceof OAuth2IntrospectionAuthenticatedPrincipal principal &&
            isCorePersonalToken(principal)
        ) {
            //personal access tokens issued by core: stored scopes, only supported ones, never tokens
            Set<String> scopes = new LinkedHashSet<>(principal.getScopes() != null ? principal.getScopes() : List.of());
            scopes.removeIf(s -> !TokenService.SUPPORTED_SCOPES.contains(ScopeUtils.base(s)));
            scopes.removeIf(s -> ScopeUtils.covers(TokenService.SCOPE_TOKENS, s));
            user = login(username, null, scopes, UserAuthentication.FLOW_PAT);
        } else {
            //basic, any other verified credential: no scopes
            user = login(username, null, Set.of(), UserAuthentication.FLOW_BASIC);
        }

        user.setDetails(auth.getDetails());
        return user;
    }

    @Override
    public UserAuthentication login(@NotNull String username) {
        return login(username, null, null, null);
    }

    @Override
    public UserAuthentication build(@NotNull String username) {
        return build(username, null);
    }

    /*
     * Boundary only: upstream claims and scopes come from the credential verified by authenticate
     */

    private UserAuthentication login(
        String username,
        @Nullable Map<String, Object> upstreamClaims,
        @Nullable Collection<String> scopes,
        @Nullable String flow
    ) {
        log.debug("login user {}", username);
        User stored = find(username);
        Map<String, Map<String, Object>> before =
            stored != null && stored.getAttributes() != null ? stored.getAttributes() : Collections.emptyMap();

        //upstream claims replace the upstream namespace
        Map<String, Map<String, Object>> attributes = new HashMap<>(before);
        if (upstreamClaims != null) {
            attributes.put(UPSTREAM_NAMESPACE, normalize(upstreamClaims));
        }

        //first login: a new id, stored with the record below
        String id = stored != null ? stored.getId() : idGenerator.generateKey();
        String[] assigned = stored != null ? stored.getRoles() : null;
        UserAuthentication user = create(id, username, assigned, attributes, scopes);
        process(user);
        user.setFlow(flow);

        //store changes, creating the user at the first login
        Map<String, Map<String, Object>> changes = diff(before, user.getAttributes());
        if (userRepository != null && (stored == null || !changes.isEmpty())) {
            User saved;
            try {
                saved = userRepository.merge(username, id, changes);
            } catch (RuntimeException e) {
                log.error("error storing attributes of user {}: {}", username, e.getMessage());
                throw new AuthenticationServiceException("error storing user attributes", e);
            }

            //concurrent first logins: the record keeps the id of the first one, never return another
            if (!id.equals(saved.getId())) {
                user = create(saved.getId(), username, assigned, attributes, scopes);
                process(user);
                user.setFlow(flow);
            } else if (stored == null) {
                //the first login created the record
                UserAuthenticationHelper.publish(
                    user,
                    UserAuthenticationHelper.AUDIT_USER_CREATE,
                    "ok",
                    new LinkedHashMap<>(),
                    auditPublisher != null ? auditPublisher::publish : null
                );
            }
        }

        return user;
    }

    private UserAuthentication build(String username, @Nullable Collection<String> scopes) {
        log.debug("build identity for user {}", username);
        User stored = find(username);

        UserAuthentication user = create(
            stored != null ? stored.getId() : idGenerator.generateKey(),
            username,
            stored != null ? stored.getRoles() : null,
            stored != null ? stored.getAttributes() : null,
            scopes
        );
        process(user);

        return user;
    }

    /*
     * Identity
     */

    private UserAuthentication create(
        String id,
        String username,
        @Nullable String[] assigned,
        @Nullable Map<String, Map<String, Object>> attributes,
        @Nullable Collection<String> scopes
    ) {
        //roles: assigned plus mapped from upstream, never a scope
        Set<String> roles = new LinkedHashSet<>();
        if (assigned != null) {
            roles.addAll(Arrays.asList(assigned));
        }
        roles.addAll(upstreamRoles(attributes != null ? attributes.get(UPSTREAM_NAMESPACE) : null));
        roles.removeIf(r -> r == null || r.startsWith(UserAuthentication.SCOPE_PREFIX));

        //projects the credential is restricted to (`project:<name>`): none means all the projects of the user.
        //Identities without a credential (null scopes: async work, owner context) are never restricted
        Set<String> projectScopes = scopes == null
            ? Set.of()
            : scopes
                .stream()
                .filter(sc -> sc != null && ScopeUtils.isDerived(sc))
                .filter(sc -> TokenService.SCOPE_PROJECT.equals(ScopeUtils.base(sc)))
                .collect(Collectors.toSet());
        Predicate<String> allowed = p ->
            projectScopes.isEmpty() ||
            ScopeUtils.covers(projectScopes, TokenService.SCOPE_PROJECT + ScopeUtils.SEPARATOR + p);

        Set<GrantedAuthority> authorities = new HashSet<>();
        authorities.add(new SimpleGrantedAuthority(ROLE_USER));
        //roles: scoped roles (`<project>:<role>`) only for the allowed projects, global ones (ROLE_ADMIN) always
        roles
            .stream()
            .filter(r -> !r.contains(":") || allowed.test(r.substring(0, r.indexOf(':'))))
            .forEach(r -> authorities.add(new SimpleGrantedAuthority(r)));

        //scopes of the verified credential
        if (scopes != null) {
            scopes
                .stream()
                .filter(StringUtils::hasText)
                .forEach(sc -> authorities.add(new SimpleGrantedAuthority(UserAuthentication.SCOPE_PREFIX + sc)));

            //no api scope means the full api
            if (scopes.stream().noneMatch(sc -> sc != null && TokenService.SCOPE_API.equals(ScopeUtils.base(sc)))) {
                authorities.add(new SimpleGrantedAuthority(UserAuthentication.SCOPE_PREFIX + TokenService.SCOPE_API));
            }
            //no mcp scope means full mcp, for now: opt-in in a later release
            if (scopes.stream().noneMatch(sc -> sc != null && TokenService.SCOPE_MCP.equals(ScopeUtils.base(sc)))) {
                authorities.add(new SimpleGrantedAuthority(UserAuthentication.SCOPE_PREFIX + TokenService.SCOPE_MCP));
            }
        }

        //project authorities, always recomputed, only for the allowed projects
        if (projectAuthHelper != null) {
            //derive a scoped ADMIN role from ownership of projects
            projectAuthHelper
                .findIdsByCreatedBy(username)
                .stream()
                .filter(allowed)
                .forEach(p -> authorities.add(new SimpleGrantedAuthority(p + ":" + ROLE_ADMIN)));

            //derive a scoped USER role from sharing of projects, *public* sharing included
            //TODO make configurable?
            projectAuthHelper
                .findIdsBySharedTo(username)
                .stream()
                .filter(allowed)
                .forEach(p -> authorities.add(new SimpleGrantedAuthority(p + ":" + ROLE_USER)));
            projectAuthHelper
                .findIdsBySharedTo("*")
                .stream()
                .filter(allowed)
                .forEach(p -> authorities.add(new SimpleGrantedAuthority(p + ":" + ROLE_USER)));
        }

        return new UserAuthentication(id, username, roles.toArray(String[]::new), attributes, authorities);
    }

    private void process(UserAuthentication user) {
        List<Credentials> credentials = providers
            .stream()
            .map(p -> p.process(user))
            .filter(Objects::nonNull)
            .map(c -> (Credentials) c)
            .collect(Collectors.toList());

        user.setCredentials(credentials);
    }

    //explicit mapping of upstream roles: admin and scoped roles as they are, anything else is a project USER
    private Set<String> upstreamRoles(@Nullable Map<String, Object> claims) {
        Set<String> roles = new LinkedHashSet<>();
        if (claims == null) {
            return roles;
        }

        for (String claim : rolesClaims) {
            Object value = claims.get(claim);
            Collection<?> values =
                value instanceof Collection<?> c ? c : value != null ? List.of(value) : Collections.emptyList();
            values
                .stream()
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .filter(StringUtils::hasText)
                .forEach(r -> roles.add(ROLE_ADMIN.equals(r) || r.contains(":") ? r : r + ":" + ROLE_USER));
        }

        return roles;
    }

    /*
     * Helpers
     */

    private boolean isCoreToken(JwtAuthenticationToken jwt) {
        String iss = jwt.getToken().getClaimAsString(JwtClaimNames.ISS);
        return issuer != null && issuer.equals(iss);
    }

    //opaque tokens are personal access tokens only when issued by core: never by the token type alone
    private boolean isCorePersonalToken(OAuth2IntrospectionAuthenticatedPrincipal pat) {
        return issuer != null && issuer.equals(pat.getClaimAsString(OAuth2TokenIntrospectionClaimNames.ISS));
    }

    @Nullable
    private User find(String username) {
        return userRepository != null ? userRepository.find(username) : null;
    }

    //claims as plain JSON types: in memory as they will be stored
    private static Map<String, Object> normalize(Map<String, Object> claims) {
        try {
            return mapper.readValue(mapper.writeValueAsString(claims), CLAIMS_TYPE);
        } catch (JsonProcessingException e) {
            throw new AuthenticationServiceException("invalid upstream claims", e);
        }
    }

    //changes per namespace and key, removed keys as null
    private static Map<String, Map<String, Object>> diff(
        Map<String, Map<String, Object>> before,
        Map<String, Map<String, Object>> after
    ) {
        Map<String, Map<String, Object>> changes = new HashMap<>();

        after.forEach((ns, values) -> {
            Map<String, Object> previous = before.getOrDefault(ns, Collections.emptyMap());
            values.forEach((key, value) -> {
                if (!Objects.equals(previous.get(key), value)) {
                    changes.computeIfAbsent(ns, k -> new HashMap<>()).put(key, value);
                }
            });
        });

        before.forEach((ns, values) -> {
            Map<String, Object> current = after.getOrDefault(ns, Collections.emptyMap());
            values
                .keySet()
                .stream()
                .filter(key -> !current.containsKey(key))
                .forEach(key -> changes.computeIfAbsent(ns, k -> new HashMap<>()).put(key, null));
        });

        return changes;
    }
}
