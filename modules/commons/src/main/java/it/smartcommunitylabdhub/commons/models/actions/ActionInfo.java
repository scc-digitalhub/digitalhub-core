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

package it.smartcommunitylabdhub.commons.models.actions;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.Nullable;
import java.util.List;

/**
 * An action callers can invoke on objects of a kind ({@code POST /{id}/{action}}): an actionable event of
 * the lifecycle or a logical action, without distinction.
 *
 * @param name   the action name
 * @param states the states the action is available from, empty for any state: callers resolve them
 *               against the current state of the object
 * @param input  the JSON schema of the input, absent when the action takes no input
 * @param output the entity of the result (ex. RUN), as in schemas
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ActionInfo(String name, List<String> states, @Nullable JsonNode input, String output) {
    public ActionInfo {
        states = states != null ? List.copyOf(states) : List.of();
    }
}
