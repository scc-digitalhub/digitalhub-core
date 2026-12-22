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

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;

/**
 * Token endpoint errors (RFC 6749 §5.2), written as the standard JSON error
 * response by the token endpoint.
 */
public final class TokenErrors {

    private TokenErrors() {}

    //missing or malformed parameter
    public static TokenErrorException invalidRequest(String description) {
        return error(OAuth2ErrorCodes.INVALID_REQUEST, description);
    }

    //client authentication failed, or a client not matching the configured one
    public static TokenErrorException invalidClient(String description) {
        return error(OAuth2ErrorCodes.INVALID_CLIENT, description);
    }

    //grant not valid: wrong credentials, refresh token used or expired, bad code or verifier, bad subject token
    public static TokenErrorException invalidGrant(String description) {
        return error(OAuth2ErrorCodes.INVALID_GRANT, description);
    }

    //grant type unknown or not enabled
    public static TokenErrorException unsupportedGrantType(String description) {
        return error(OAuth2ErrorCodes.UNSUPPORTED_GRANT_TYPE, description);
    }

    private static TokenErrorException error(String code, String description) {
        return new TokenErrorException(new OAuth2Error(code, description, null));
    }
}
