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

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A state objects of a kind can take ({@code GET /{id}/states}), with its properties. The transitions between
 * states are internal: callers see the states, never the graph.
 *
 * @param name        the state name, as in {@code status.state}
 * @param isTransient true when core leaves the state on its own: the state has a transition without an event
 *                    (a callback, reached when core observes something). Objects in a transient state are still
 *                    progressing; the others wait for a caller or are final.
 */
public record StateInfo(String name, @JsonProperty("transient") boolean isTransient) {}
