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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.lang.Nullable;

/**
 * Opaque pagination cursor of {@code list}: offset and limit of the next page, bound to the request it continues
 * (a digest of entity, project, filters and options), plus the continuation token of a store when the listing
 * comes from one (files). The encoding may change (ex. keyset) without changing the contract.
 */
public record Cursor(long offset, int limit, String request, @Nullable String token) {
    private static final String SEPARATOR = ":";

    public Cursor(long offset, int limit, String request) {
        this(offset, limit, request, null);
    }

    public String encode() {
        String raw = offset + SEPARATOR + limit + SEPARATOR + request + (token != null ? SEPARATOR + token : "");
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Decode a cursor and check it continues the given request.
     */
    public static Cursor decode(String value, String request) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
            String[] parts = raw.split(SEPARATOR, 4);
            if (parts.length < 3) {
                throw new IllegalArgumentException();
            }
            Cursor cursor = new Cursor(
                Long.parseLong(parts[0]),
                Integer.parseInt(parts[1]),
                parts[2],
                parts.length == 4 ? parts[3] : null
            );
            if (cursor.offset() < 0 || cursor.limit() < 1) {
                throw new IllegalArgumentException();
            }
            if (!cursor.request().equals(request)) {
                throw McpToolException.invalidArgument(
                    "cursor used with a different request",
                    null,
                    "repeat the same entity, project, filters and options, or list again without cursor"
                );
            }
            return cursor;
        } catch (McpToolException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw McpToolException.invalidArgument("invalid cursor", null, "list again without cursor");
        }
    }

    /**
     * A digest identifying a request: any canonical representation of what the cursor depends on.
     */
    public static String digest(String canonical) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
