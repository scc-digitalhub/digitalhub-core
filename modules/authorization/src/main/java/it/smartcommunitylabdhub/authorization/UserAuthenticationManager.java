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

package it.smartcommunitylabdhub.authorization;

import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;

/**
 * Authentication TO core (the boundary) and the core identity builder.
 *
 * Upstream credentials are seen only here: once verified they become a {@link UserAuthentication} built from the user
 * record, the same way for every path.
 */
public interface UserAuthenticationManager extends AuthenticationManager {
    /**
     * Verify the given credential via the configured providers, then resolve the identity: a core access token only
     * builds it, any other credential (upstream tokens, personal access tokens, basic) is a login.
     */
    @Override
    public UserAuthentication authenticate(Authentication authentication) throws AuthenticationException;

    /**
     * Login of an already verified user, with no upstream claims: build the identity and store the attribute changes.
     * Creates the user record at the first login. No scopes: upstream claims and scopes are taken only by
     * {@link #authenticate(Authentication)}, from the credential it verified.
     */
    public UserAuthentication login(@NotNull String username);

    /**
     * Build the identity of the given user from the user record, storing nothing (ex. async work on behalf of the
     * owner). No scopes.
     */
    public UserAuthentication build(@NotNull String username);
}
