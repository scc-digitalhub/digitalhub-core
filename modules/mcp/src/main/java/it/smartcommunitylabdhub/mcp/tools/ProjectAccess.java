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

import org.springframework.lang.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Authorization of tool calls: MCP is a boundary and checks the same roles as the API on project paths, members of
 * the project ({@code <project>:ROLE_USER}, {@code <project>:ROLE_ADMIN}) or {@code ROLE_ADMIN}. Project restrictions
 * of the token ({@code project:<name>}) are already applied to these authorities at the boundary.
 */
public final class ProjectAccess {

    private ProjectAccess() {}

    public static boolean isMember(@Nullable Authentication auth, @Nullable String project) {
        if (auth == null || project == null) {
            return false;
        }

        return auth
            .getAuthorities()
            .stream()
            .map(GrantedAuthority::getAuthority)
            .anyMatch(a ->
                "ROLE_ADMIN".equals(a) || (project + ":ROLE_USER").equals(a) || (project + ":ROLE_ADMIN").equals(a)
            );
    }

    public static boolean isMember(@Nullable String project) {
        return isMember(SecurityContextHolder.getContext().getAuthentication(), project);
    }

    /**
     * Require the caller to be a member of the project
     */
    public static void require(@Nullable String project) {
        if (!isMember(project)) {
            throw new McpToolException(McpToolException.FORBIDDEN, "access denied to project " + project);
        }
    }
}
