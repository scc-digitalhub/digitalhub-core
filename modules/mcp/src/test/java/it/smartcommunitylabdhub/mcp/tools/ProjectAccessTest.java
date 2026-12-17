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

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;

class ProjectAccessTest {

    @Test
    void membersAndAdminsOnly() {
        assertThat(ProjectAccess.isMember(auth("ROLE_USER", "p1:ROLE_USER"), "p1")).isTrue();
        assertThat(ProjectAccess.isMember(auth("ROLE_USER", "p1:ROLE_ADMIN"), "p1")).isTrue();
        assertThat(ProjectAccess.isMember(auth("ROLE_USER", "ROLE_ADMIN"), "p1")).isTrue();

        assertThat(ProjectAccess.isMember(auth("ROLE_USER", "p2:ROLE_USER"), "p1")).isFalse();
        assertThat(ProjectAccess.isMember(auth("ROLE_USER", "p1:ROLE_USER"), null)).isFalse();
        assertThat(ProjectAccess.isMember(null, "p1")).isFalse();
    }

    private static TestingAuthenticationToken auth(String... authorities) {
        return new TestingAuthenticationToken("user", null, authorities);
    }
}
