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

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import it.smartcommunitylabdhub.commons.models.schemas.Schema;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;

@AllArgsConstructor
@Builder
public class SchemaImpl implements Schema, Serializable {

    private final String kind;

    @JsonIgnore
    private final String entity;

    private final List<Of> of;

    @JsonIgnore
    private final transient JsonNode schema;

    @JsonIgnore
    private final transient JsonNode uiSchema;

    @Override
    public String kind() {
        return kind;
    }

    @Override
    public List<Of> of() {
        return of != null ? of : Collections.emptyList();
    }

    @Override
    public String entity() {
        return entity;
    }

    @Override
    public JsonNode schema() {
        return schema;
    }

    @Override
    public JsonNode uiSchema() {
        return uiSchema;
    }
}
