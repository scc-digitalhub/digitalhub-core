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

import com.fasterxml.jackson.databind.ObjectMapper;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.lifecycle.locks.EntityLockException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

class McpErrorsTest {

    @Test
    void knownFailuresAreMapped() {
        assertThat(McpErrors.map(new NoSuchEntityException()).getError()).isEqualTo(McpToolException.NOT_FOUND);
        assertThat(McpErrors.map(new AccessDeniedException("x")).getError()).isEqualTo(McpToolException.FORBIDDEN);
        assertThat(McpErrors.map(new IllegalArgumentException("bad")))
            .satisfies(e -> {
                assertThat(e.getError()).isEqualTo(McpToolException.INVALID_ARGUMENT);
                assertThat(e.getMessage()).isEqualTo("bad");
            });

        McpToolException busy = McpErrors.map(new EntityLockException("locked"));
        assertThat(busy.getError()).isEqualTo(McpToolException.BUSY);
        assertThat(busy.isRetryable()).isTrue();
    }

    @Test
    void mappingFailuresGiveThePathOnly() {
        IllegalArgumentException failure = null;
        try {
            new ObjectMapper().convertValue(Map.of("labels", "x"), Labels.class);
        } catch (IllegalArgumentException e) {
            failure = e;
        }

        McpToolException e = McpErrors.map(failure);
        assertThat(e.getError()).isEqualTo(McpToolException.INVALID_SPEC);
        assertThat(e.getMessage()).isEqualTo("invalid object");
        assertThat(e.getDetails()).isEqualTo(List.of(Map.of("path", "labels", "message", "invalid value")));
    }

    @Test
    void rejectedExecutionIsBusy() {
        McpToolException e = McpErrors.map(new RejectedExecutionException("full"));

        assertThat(e.getError()).isEqualTo(McpToolException.BUSY);
        assertThat(e.isRetryable()).isTrue();
    }

    @Test
    void unknownFailuresDoNotLeak() {
        McpToolException e = McpErrors.map(new IllegalStateException("db password is wrong"));

        assertThat(e.getError()).isEqualTo(McpToolException.INTERNAL);
        assertThat(e.getMessage()).isEqualTo("internal error");
        assertThat(e.getDetails()).isInstanceOfSatisfying(Map.class, d -> assertThat(d).containsKey("correlation_id"));
    }

    @Test
    void payloadOmitsEmptyFields() {
        Map<String, Object> payload = McpErrors.payload(McpToolException.invalidArgument("bad"));

        assertThat(payload).containsOnlyKeys("error", "message", "retryable");
    }

    public static class Labels {

        public List<Integer> labels;
    }
}
