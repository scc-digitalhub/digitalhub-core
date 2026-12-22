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

package it.smartcommunitylabdhub.authorization.model;

import it.smartcommunitylabdhub.authorization.utils.OpaqueIdGenerator;
import it.smartcommunitylabdhub.commons.Keys;
import it.smartcommunitylabdhub.commons.infrastructure.Credentials;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.util.Assert;

/**
 * The core identity of a user: never the upstream credential used to authenticate.
 *
 * Built from the user record (roles, attributes) by the identity builder, the same way for every path (API, tokens,
 * owner context for async work). Attributes are nested by namespace; credentials providers may change the entries of
 * their own namespace while processing, changes are stored only at login.
 */
public class UserAuthentication extends AbstractAuthenticationToken {

    private static final long serialVersionUID = Keys.SERIAL_VERSION_UID;

    /**
     * Namespace of the upstream claims, copied as they are at login
     */
    public static final String UPSTREAM_NAMESPACE = "oidc";

    /**
     * Prefix of the authorities holding the scopes of the verified credential, added only by the identity builder at
     * the boundary: never a role
     */
    public static final String SCOPE_PREFIX = "SCOPE_";

    /**
     * Flows: how the credential was verified at the boundary
     */
    public static final String FLOW_TOKEN = "token";
    public static final String FLOW_EXCHANGE = "exchange";
    public static final String FLOW_OIDC = "oidc";
    public static final String FLOW_PAT = "pat";
    public static final String FLOW_BASIC = "basic";

    //no stored user to take the id from (ex. built with a username only)
    private static final OpaqueIdGenerator IDS = new OpaqueIdGenerator();

    private final String id;
    private final String username;
    private final String[] roles;
    private final Map<String, Map<String, Object>> attributes;

    private List<Credentials> credentials;

    //never stored, not part of the identity (equals)
    private String flow;

    /**
     * Identity of a user with no stored record: a new opaque id
     */
    public UserAuthentication(@NotNull String username, @NotNull Collection<? extends GrantedAuthority> authorities) {
        this(IDS.generateKey(), username, null, null, authorities);
    }

    public UserAuthentication(
        @NotNull String id,
        @NotNull String username,
        @Nullable String[] roles,
        @Nullable Map<String, Map<String, Object>> attributes,
        @NotNull Collection<? extends GrantedAuthority> authorities
    ) {
        super(authorities);
        Assert.isTrue(OpaqueIdGenerator.isValid(id), "invalid user id");
        Assert.hasText(username, "username cannot be null");
        this.id = id;
        this.username = username;
        this.roles = roles != null ? roles.clone() : new String[0];

        //own mutable copy
        this.attributes = new HashMap<>();
        if (attributes != null) {
            attributes.forEach((ns, values) -> {
                if (values != null) {
                    this.attributes.put(ns, new HashMap<>(values));
                }
            });
        }

        setAuthenticated(true);
    }

    @Override
    public List<Credentials> getCredentials() {
        return credentials;
    }

    public void setCredentials(List<Credentials> credentials) {
        this.credentials = credentials;
    }

    @Override
    public Object getPrincipal() {
        return username;
    }

    @Override
    public String getName() {
        return username;
    }

    public String getUsername() {
        return username;
    }

    /**
     * Opaque id of the user, from the user record: where the username must not appear (audit). The name of the
     * authentication stays the username
     */
    public String getId() {
        return id;
    }

    /**
     * How the credential was verified at the boundary (core token, exchange, oidc, pat, basic): null for identities
     * built within core (async work, on behalf of an owner). Never stored, read by the audit trail
     */
    @Nullable
    public String getFlow() {
        return flow;
    }

    public void setFlow(@Nullable String flow) {
        this.flow = flow;
    }

    /**
     * Merged roles: assigned to the user plus mapped from upstream
     */
    public String[] getRoles() {
        return roles.clone();
    }

    /**
     * Scopes of the credential verified at the boundary (empty for identities built for async work): read only,
     * checked at request boundaries, never copied into issued tokens
     */
    public Set<String> getScopes() {
        return getAuthorities()
            .stream()
            .map(GrantedAuthority::getAuthority)
            .filter(a -> a != null && a.startsWith(SCOPE_PREFIX))
            .map(a -> a.substring(SCOPE_PREFIX.length()))
            .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Attributes nested by namespace: the live map
     */
    public Map<String, Map<String, Object>> getAttributes() {
        return attributes;
    }

    @Nullable
    public Map<String, Object> getAttributes(@NotNull String namespace) {
        return attributes.get(namespace);
    }

    @Nullable
    public Object getAttribute(@NotNull String namespace, @NotNull String key) {
        Map<String, Object> values = attributes.get(namespace);
        return values != null ? values.get(key) : null;
    }

    /**
     * Set (or remove, with null) an attribute of the given namespace
     */
    public void setAttribute(@NotNull String namespace, @NotNull String key, @Nullable Object value) {
        Assert.hasText(namespace, "namespace can not be null");
        Assert.hasText(key, "key can not be null");
        if (value == null) {
            Map<String, Object> values = attributes.get(namespace);
            if (values != null) {
                values.remove(key);
                if (values.isEmpty()) {
                    attributes.remove(namespace);
                }
            }
        } else {
            attributes.computeIfAbsent(namespace, k -> new HashMap<>()).put(key, value);
        }
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof UserAuthentication other)) {
            return false;
        }
        return super.equals(obj) && username.equals(other.username);
    }

    @Override
    public int hashCode() {
        return 31 * super.hashCode() + username.hashCode();
    }
}
