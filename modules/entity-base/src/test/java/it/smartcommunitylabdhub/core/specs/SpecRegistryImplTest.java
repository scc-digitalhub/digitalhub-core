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

package it.smartcommunitylabdhub.core.specs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.commons.jackson.JacksonMapper;
import it.smartcommunitylabdhub.commons.models.schemas.Schema;
import it.smartcommunitylabdhub.commons.models.specs.Spec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Spec registry: parents declared with {@code @SpecOf}, exposed as {@code Schema.of} and used to filter schemas
 */
class SpecRegistryImplTest {

    private SpecRegistryImpl<Child> registry;

    @BeforeEach
    void setUp() {
        registry = new SpecRegistryImpl<>(Child.class);
    }

    private <S extends Spec> void register(Class<S> spec) {
        registry.registerSpec(
            spec.getAnnotation(SpecType.class),
            spec,
            () -> {
                try {
                    return spec.getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
        );
    }

    @Test
    void specWithoutParentsHasEmptyOf() {
        register(PlainSpec.class);

        assertThat(registry.getSchema("plain").of()).isEmpty();
    }

    @Test
    void parentsAreExposedWithEntityNames() {
        register(ChildBSpec.class);

        assertThat(registry.getSchema("child-b:run").of()).containsExactly(
            new Schema.Of("PARENT", "p1"),
            new Schema.Of("OTHER", "o1:x")
        );
    }

    @Test
    void listByParentReturnsOnlyItsChildren() {
        register(PlainSpec.class);
        register(ChildASpec.class);
        register(ChildBSpec.class);

        assertThat(registry.listSchemas(new Schema.Of("PARENT", "p1")))
            .extracting(Schema::kind)
            .containsExactlyInAnyOrder("child-a", "child-b:run");
        assertThat(registry.listSchemas(new Schema.Of("OTHER", "o1:x")))
            .extracting(Schema::kind)
            .containsExactly("child-b:run");
        assertThat(registry.listSchemas(new Schema.Of("OTHER", "o1"))).isEmpty();
        assertThat(registry.listSchemas(new Schema.Of("PARENT", "missing"))).isEmpty();
        assertThat(registry.listSchemas()).hasSize(3);
    }

    @Test
    void listByParentIgnoresEntityCase() {
        register(ChildASpec.class);

        assertThat(registry.listSchemas(Schema.Of.parse("parent:p1")))
            .extracting(Schema::kind)
            .containsExactly("child-a");
    }

    @Test
    void schemaJsonHasOfAndNoRuntime() throws Exception {
        register(ChildASpec.class);

        JsonNode json = JacksonMapper.OBJECT_MAPPER.valueToTree(registry.getSchema("child-a"));

        assertThat(json.has("runtime")).isFalse();
        assertThat(json.get("kind").asText()).isEqualTo("child-a");
        assertThat(json.get("of")).hasSize(1);
        assertThat(json.get("of").get(0).get("entity").asText()).isEqualTo("PARENT");
        assertThat(json.get("of").get(0).get("kind").asText()).isEqualTo("p1");
    }

    @Test
    void schemaJsonHasEmptyOfWithoutParents() throws Exception {
        register(PlainSpec.class);

        JsonNode json = JacksonMapper.OBJECT_MAPPER.valueToTree(registry.getSchema("plain"));

        assertThat(json.get("of")).isEmpty();
    }

    @Test
    void parseSplitsOnTheFirstColon() {
        Schema.Of of = Schema.Of.parse("task:python+job:run");

        assertThat(of.entity()).isEqualTo("TASK");
        assertThat(of.kind()).isEqualTo("python+job:run");
        assertThat(of.toString()).isEqualTo("TASK:python+job:run");
    }

    @Test
    void parseRejectsInvalidValues() {
        for (String value : new String[] { null, "", "function", ":python", "function:" }) {
            assertThatThrownBy(() -> Schema.Of.parse(value)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
