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

package it.smartcommunitylabdhub.authorization.exceptions;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;

/**
 * A token endpoint error (RFC 6749 §5.2) raised by a granter, see {@link TokenErrors}. Distinct from the
 * {@link OAuth2AuthenticationException}s of Spring's providers (ex. {@code invalid_token} from a bearer
 * token verifier), which are not token endpoint errors.
 */
public class TokenErrorException extends OAuth2AuthenticationException {

    public TokenErrorException(OAuth2Error error) {
        super(error, error.getDescription());
    }
}
