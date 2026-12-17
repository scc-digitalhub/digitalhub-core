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

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import it.smartcommunitylabdhub.commons.models.queries.SearchFilter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FilterBinderTest {

    @Test
    void setsFieldsWithConversion() {
        TestFilter filter = FilterBinder.bind(new TestFilter(), Map.of("name", "a", "size", 3), Set.of(), null);

        assertThat(filter.getName()).isEqualTo("a");
        assertThat(filter.getSize()).isEqualTo(3);
    }

    @Test
    void unknownAndExcludedFieldsAreRejected() {
        assertThatThrownBy(() ->
            FilterBinder.bind(new TestFilter(), Map.of("other", "x", "project", "p1"), Set.of("project"), null)
        )
            .isInstanceOfSatisfying(McpToolException.class, e -> {
                assertThat(e.getMessage()).isEqualTo("unsupported filters: other, project");
                assertThat(e.getHint()).isEqualTo("valid filters: name, size");
            });
    }

    @Test
    void invalidValuesAreRejected() {
        assertThatThrownBy(() -> FilterBinder.bind(new TestFilter(), Map.of("size", "big"), Set.of(), null))
            .isInstanceOfSatisfying(McpToolException.class, e -> {
                assertThat(e.getMessage()).isEqualTo("invalid filters");
                assertThat(e.getDetails()).isInstanceOfSatisfying(List.class, d -> assertThat(d).hasSize(1));
            });
        assertThatThrownBy(() -> FilterBinder.bind(new TestFilter(), Map.of("name", List.of("a")), Set.of(), null))
            .isInstanceOf(McpToolException.class);
    }

    public static class TestFilter implements EntityFilter<BaseDTO> {

        private String name;
        private String project;
        private Integer size;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getProject() {
            return project;
        }

        public void setProject(String project) {
            this.project = project;
        }

        public Integer getSize() {
            return size;
        }

        public void setSize(Integer size) {
            this.size = size;
        }

        @Override
        public SearchFilter<BaseDTO> toSearchFilter() {
            return null;
        }
    }
}
