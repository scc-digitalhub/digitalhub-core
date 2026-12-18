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

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GetToolTest {

    @Test
    void parsesKeys() {
        assertThat(GetTool.parse("store://p1/artifact/artifact/a1:123")).isEqualTo(
            new GetTool.KeyParts("p1", "artifact", "artifact", "a1", "123")
        );
        assertThat(GetTool.parse("store://p1/artifact/artifact/a1")).isEqualTo(
            new GetTool.KeyParts("p1", "artifact", "artifact", "a1", null)
        );
    }

    @Test
    void rejectsInvalidKeys() {
        assertThatThrownBy(() -> GetTool.parse("store://p1"))
            .isInstanceOfSatisfying(McpToolException.class, e ->
                assertThat(e.getError()).isEqualTo(McpToolException.INVALID_ARGUMENT)
            );
    }

    @Test
    void largeObjectsLeaveOutTheLargestStatusFields() throws Exception {
        GetTool tool = new GetTool(null, null, new ObjectMapper());
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("state", "RUNNING");
        status.put("message", "ok");
        status.put("k8s", "x".repeat(GetTool.SIZE_CAP));
        status.put("small", "y");
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("id", "r1");
        object.put("spec", Map.of("a", "b"));
        object.put("status", status);

        Map<String, Object> capped = tool.capped(object);

        assertThat(capped.get("status")).isEqualTo(Map.of("state", "RUNNING", "message", "ok", "small", "y"));
        assertThat(capped.get("truncated")).isEqualTo(List.of("status.k8s"));
        assertThat(capped.get("spec")).isEqualTo(Map.of("a", "b"));
        //small objects are returned as they are
        assertThat(tool.capped(Map.of("id", "r1", "status", Map.of("state", "READY")))).doesNotContainKey("truncated");
    }
}
