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

package it.smartcommunitylabdhub.authorization.utils;

import jakarta.annotation.Nullable;
import java.util.Collection;
import org.springframework.util.StringUtils;

/**
 * Hierarchy of scopes: a base scope ({@code mcp}, {@code api}, {@code project}) and the scopes derived from it,
 * written {@code <base>:<modifier>} ({@code api:read}, {@code project:foo}).
 *
 * A scope covers itself and every scope derived from it; {@code <base>:write} also covers {@code <base>:read} (write
 * implies read). A check for a scope accepts any scope covering it.
 */
public final class ScopeUtils {

    public static final String SEPARATOR = ":";
    public static final String READ = "read";
    public static final String WRITE = "write";

    /**
     * The base of a scope: the part before the first separator, the scope itself when not derived
     */
    public static String base(String scope) {
        int i = scope.indexOf(SEPARATOR);
        return i < 0 ? scope : scope.substring(0, i);
    }

    /**
     * A scope derived from a base scope ({@code <base>:<modifier>})
     */
    public static boolean isDerived(String scope) {
        return scope.contains(SEPARATOR);
    }

    /**
     * Whether the granted scope covers the required one: the same scope, one derived from it, or the read scope of a
     * write scope (and those derived from it)
     */
    public static boolean covers(@Nullable String granted, @Nullable String required) {
        if (!StringUtils.hasText(granted) || !StringUtils.hasText(required)) {
            return false;
        }

        if (required.equals(granted) || required.startsWith(granted + SEPARATOR)) {
            return true;
        }

        //write implies read
        String write = SEPARATOR + WRITE;
        if (granted.endsWith(write)) {
            String read = granted.substring(0, granted.length() - write.length()) + SEPARATOR + READ;
            return required.equals(read) || required.startsWith(read + SEPARATOR);
        }

        return false;
    }

    /**
     * Whether any of the granted scopes covers the required one
     */
    public static boolean covers(@Nullable Collection<String> granted, @Nullable String required) {
        return granted != null && granted.stream().anyMatch(g -> covers(g, required));
    }

    private ScopeUtils() {}
}
