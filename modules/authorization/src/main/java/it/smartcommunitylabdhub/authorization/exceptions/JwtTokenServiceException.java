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

import it.smartcommunitylabdhub.commons.exceptions.StoreException;

public class JwtTokenServiceException extends RuntimeException {

    public JwtTokenServiceException(String message, Throwable cause) {
        super(message, cause);
    }

    public JwtTokenServiceException(String message) {
        super(message);
    }

    /**
     * A failure of the token store (the cause), not a rejected token
     */
    public boolean isStoreFailure() {
        return getCause() instanceof StoreException;
    }
}
