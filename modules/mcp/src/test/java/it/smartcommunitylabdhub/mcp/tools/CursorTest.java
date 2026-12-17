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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CursorTest {

    @Test
    void roundTrip() {
        String request = Cursor.digest("artifact|p1|latest");
        Cursor cursor = new Cursor(50, 25, request);

        assertThat(Cursor.decode(cursor.encode(), request)).isEqualTo(cursor);
    }

    @Test
    void roundTripWithToken() {
        String request = Cursor.digest("artifact|a1|files");
        Cursor cursor = new Cursor(50, 50, request, "next:token/1");

        assertThat(Cursor.decode(cursor.encode(), request)).isEqualTo(cursor);
    }

    @Test
    void differentRequestIsRejected() {
        String encoded = new Cursor(50, 25, Cursor.digest("artifact|p1|latest")).encode();

        assertThatThrownBy(() -> Cursor.decode(encoded, Cursor.digest("artifact|p2|latest")))
            .isInstanceOfSatisfying(McpToolException.class, e -> {
                assertThat(e.getError()).isEqualTo(McpToolException.INVALID_ARGUMENT);
                assertThat(e.getMessage()).isEqualTo("cursor used with a different request");
            });
    }

    @Test
    void invalidCursorIsRejected() {
        String request = Cursor.digest("artifact|p1|latest");
        String negative = new Cursor(-1, 25, request).encode();

        for (String value : new String[] { "not a cursor!", "MTI", negative }) {
            assertThatThrownBy(() -> Cursor.decode(value, request))
                .isInstanceOfSatisfying(McpToolException.class, e ->
                    assertThat(e.getMessage()).isEqualTo("invalid cursor")
                );
        }
    }
}
