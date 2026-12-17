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

package it.smartcommunitylabdhub.mcp.views;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LogsViewTest {

    @Test
    void keepsLastLines() {
        LogsView.Tail tail = LogsView.tail("a\nb\nc\nd\n", 2, 1024);

        assertThat(tail.content()).isEqualTo("c\nd");
        assertThat(tail.lines()).isEqualTo(2);
        assertThat(tail.truncated()).isTrue();
    }

    @Test
    void stopsAtBudget() {
        LogsView.Tail tail = LogsView.tail("aaaa\nbbbb\ncccc", 10, 10);

        assertThat(tail.content()).isEqualTo("bbbb\ncccc");
        assertThat(tail.bytes()).isEqualTo(10);
        assertThat(tail.truncated()).isTrue();
    }

    @Test
    void wholeTextWhenSmall() {
        LogsView.Tail tail = LogsView.tail("a\nb", 10, 1024);

        assertThat(tail.content()).isEqualTo("a\nb");
        assertThat(tail.truncated()).isFalse();
        assertThat(LogsView.tail(null, 10, 1024).lines()).isZero();
    }
}
