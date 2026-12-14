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

package it.smartcommunitylabdhub.commons.models.schemas;

import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonRawValue;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.springframework.util.StringUtils;

@JsonInclude(JsonInclude.Include.NON_NULL)
public interface Schema {
    @JsonGetter
    String kind();

    @JsonGetter
    String entity();

    /**
     * The parents of the kind, as declared by {@code @SpecOf}: empty when none
     */
    @JsonGetter
    default List<Of> of() {
        return Collections.emptyList();
    }

    @JsonIgnore
    JsonNode schema();

    @JsonRawValue
    default String getSchema() {
        return schema() == null ? null : schema().toString();
    }

    @JsonIgnore
    default JsonNode uiSchema() {
        return null;
    }

    @JsonRawValue
    default String getUiSchema() {
        return uiSchema() == null ? null : uiSchema().toString();
    }

    @JsonGetter
    default String getId() {
        return entity() + ":" + kind();
    }

    /**
     * A parent of a kind: entity name (as {@link #entity()}) and kind
     */
    record Of(String entity, String kind) implements Serializable {
        public Of {
            if (!StringUtils.hasText(entity) || !StringUtils.hasText(kind)) {
                throw new IllegalArgumentException("entity and kind are required");
            }
            entity = entity.toUpperCase(Locale.ROOT);
        }

        /**
         * Parse {@code <entity>:<kind>}, the same format as {@link Schema#getId()}: split on the first ':', kinds
         * may contain ':'. Entity names are case insensitive.
         */
        public static Of parse(String value) {
            if (value == null) {
                throw new IllegalArgumentException("invalid of, expected <entity>:<kind>");
            }
            int i = value.indexOf(':');
            if (i < 1 || i == value.length() - 1) {
                throw new IllegalArgumentException("invalid of, expected <entity>:<kind>");
            }
            return new Of(value.substring(0, i), value.substring(i + 1));
        }

        @Override
        public String toString() {
            return entity + ":" + kind;
        }
    }
}
