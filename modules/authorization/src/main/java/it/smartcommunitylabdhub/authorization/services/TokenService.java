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

package it.smartcommunitylabdhub.authorization.services;

import it.smartcommunitylabdhub.authorization.model.PersonalAccessToken;
import it.smartcommunitylabdhub.authorization.model.RefreshToken;
import it.smartcommunitylabdhub.authorization.model.TokenResponse;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface TokenService {
    /*
     * Scopes: what a token issued by core may be used for, on top of the identity. A token without scopes gets
     * nothing beyond the default access. Checked only at request boundaries (filter chains, controllers).
     */
    public static final String SCOPE_OPENID = "openid";
    public static final String SCOPE_PROFILE = "profile";
    public static final String SCOPE_CREDENTIALS = "credentials";
    public static final String SCOPE_OFFLINE_ACCESS = "offline_access";
    //token management API, only for interactive logins
    public static final String SCOPE_TOKENS = "tokens";
    //the API (`/api/**`): no api scope means the full API, `api:read` / `api:write` restrict it
    public static final String SCOPE_API = "api";
    //projects: no project scope (or `project`) means all the projects of the user, `project:<name>` restricts to it
    public static final String SCOPE_PROJECT = "project";
    //the MCP server (`/mcp`): granted by interactive logins; no mcp scope means full MCP for now (opt-in later)
    public static final String SCOPE_MCP = "mcp";

    //base scopes: a scope is supported when its base is (ex. `api:read`, `project:foo`)
    public static final Set<String> SUPPORTED_SCOPES = Set.of(
        SCOPE_OPENID,
        SCOPE_PROFILE,
        SCOPE_CREDENTIALS,
        SCOPE_OFFLINE_ACCESS,
        SCOPE_TOKENS,
        SCOPE_API,
        SCOPE_PROJECT,
        SCOPE_MCP
    );

    //base scopes whose derived scopes restrict a token (ex. `api:read`, `project:foo`)
    public static final Set<String> RESTRICTABLE_SCOPES = Set.of(SCOPE_API, SCOPE_PROJECT, SCOPE_MCP);

    TokenResponse generatePersonalAccessToken(
        @NotNull UserAuthentication authentication,
        @Nullable List<String> scopes
    );
    TokenResponse generatePersonalAccessToken(
        @NotNull UserAuthentication authentication,
        String name,
        @Nullable List<String> scopes
    );

    /**
     * Issue an access token for the given logical request: the service derives the scopes from it (never read from
     * the identity), writes them in the `scope` claim and stores them in the refresh token. Not for exchange, no token
     * management.
     */
    TokenResponse generateAccessToken(
        @NotNull UserAuthentication authentication,
        boolean withCredentials,
        boolean withRefresh
    );

    /**
     * As above, optionally valid for exchange. No token management.
     */
    TokenResponse generateAccessToken(
        @NotNull UserAuthentication authentication,
        boolean withCredentials,
        boolean withRefresh,
        boolean withExchange
    );

    /**
     * As above, optionally with token management (`withTokens`) and MCP (`withMcp`): only interactive logins and their
     * refreshes ask for token management; MCP also when requested on exchange, within the subject token's scopes.
     */
    TokenResponse generateAccessToken(
        @NotNull UserAuthentication authentication,
        boolean withCredentials,
        boolean withRefresh,
        boolean withExchange,
        boolean withTokens,
        boolean withMcp
    );

    /**
     * As above, carrying the restrictions of the given scopes (ex. the stored scopes of the personal access token being
     * exchanged): only the scopes derived from a restrictable base (`api:read`, `project:foo`) are applied, anything
     * else is decided by the flags.
     */
    TokenResponse generateAccessToken(
        @NotNull UserAuthentication authentication,
        boolean withCredentials,
        boolean withRefresh,
        boolean withExchange,
        boolean withTokens,
        boolean withMcp,
        @Nullable Collection<String> scopes
    );

    /**
     * As above, for the given grant (OAuth `grant_type`) and the token presented to obtain it (`subject_token`, its id
     * only): recorded with the tokens in the audit
     */
    TokenResponse generateAccessToken(
        @NotNull UserAuthentication authentication,
        boolean withCredentials,
        boolean withRefresh,
        boolean withExchange,
        boolean withTokens,
        boolean withMcp,
        @Nullable Collection<String> scopes,
        @Nullable String grantType,
        @Nullable String subjectToken
    );

    //TODO evaluate common interface for all token types
    public List<PersonalAccessToken> getPersonalAccessTokens(@NotNull UserAuthentication authentication);

    public @Nullable PersonalAccessToken getPersonalAccessToken(
        @NotNull UserAuthentication authentication,
        @NotNull String tokenId
    );

    public void revokePersonalAccessToken(@NotNull UserAuthentication authentication, @NotNull String tokenId);

    public List<RefreshToken> getRefreshTokens(@NotNull UserAuthentication authentication);

    public @Nullable RefreshToken getRefreshToken(
        @NotNull UserAuthentication authentication,
        @NotNull String tokenId
    );

    public void revokeRefreshToken(@NotNull UserAuthentication authentication, @NotNull String tokenId);
}
