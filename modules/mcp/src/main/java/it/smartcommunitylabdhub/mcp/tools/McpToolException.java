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

package it.smartcommunitylabdhub.mcp.tools;

import lombok.Getter;
import org.springframework.lang.Nullable;

/**
 * A refusal of a tool call, returned to the client as a tool result with {@code isError}: nothing was written.
 */
@Getter
public class McpToolException extends RuntimeException {

    public static final String NOT_FOUND = "not_found";
    public static final String INVALID_SPEC = "invalid_spec";
    public static final String INVALID_ARGUMENT = "invalid_argument";
    public static final String INVALID_TRANSITION = "invalid_transition";
    public static final String DUPLICATE = "duplicate";
    public static final String FORBIDDEN = "forbidden";
    public static final String BUSY = "busy";
    public static final String INTERNAL = "internal";

    private final String error;

    @Nullable
    private final transient Object details;

    @Nullable
    private final String hint;

    private final boolean retryable;

    public McpToolException(String error, String message) {
        this(error, message, null, null, false);
    }

    public McpToolException(String error, String message, @Nullable Object details, @Nullable String hint) {
        this(error, message, details, hint, false);
    }

    public McpToolException(
        String error,
        String message,
        @Nullable Object details,
        @Nullable String hint,
        boolean retryable
    ) {
        super(message);
        this.error = error;
        this.details = details;
        this.hint = hint;
        this.retryable = retryable;
    }

    public static McpToolException invalidArgument(String message) {
        return new McpToolException(INVALID_ARGUMENT, message);
    }

    public static McpToolException invalidArgument(String message, @Nullable Object details, @Nullable String hint) {
        return new McpToolException(INVALID_ARGUMENT, message, details, hint);
    }
}
