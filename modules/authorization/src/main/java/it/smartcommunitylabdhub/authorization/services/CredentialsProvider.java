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

import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.commons.infrastructure.Credentials;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;

/**
 * Credentials for a core identity: providers never see upstream credentials.
 *
 * Two distinct phases:
 * <ul>
 * <li>{@link #process(UserAuthentication)} runs on every identity build: it derives the credentials (ex. claims of
 * core tokens, inputs for {@link #get(UserAuthentication)}) from the identity attributes and may change the entries of
 * the provider's own namespace. Changes are stored only at login. It must stay cheap and local: no remote calls.</li>
 * <li>{@link #get(UserAuthentication)} reads the identity and gives back credentials: changes to the identity made
 * there are not supported and never stored.</li>
 * </ul>
 */
public interface CredentialsProvider<C extends Credentials> {
    /*
     * Process the identity to derive credentials, added to the identity by the manager
     */
    @Nullable
    default Credentials process(@NotNull UserAuthentication auth) {
        return null;
    }

    /*
     * Generate or get a set of credentials for the given identity: read only
     */
    @Nullable
    C get(@NotNull UserAuthentication auth);
}
