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

package it.smartcommunitylabdhub.commons.annotations.common;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares the parent of a spec kind, on the child only: "this kind is a child of that kind".
 *
 * <p>Relations are at kind level: the instance binding stays in the spec keys (ex. {@code run.spec.task}).
 * A spec declares at most one parent per entity.
 *
 * <ul>
 *   <li>executable specs (function, workflow...): no parent, their kind is the runtime
 *   <li>task specs: exactly one parent, the executable
 *   <li>run specs: exactly two parents, the task and the same executable as the task
 * </ul>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Documented
@Repeatable(SpecOf.List.class)
public @interface SpecOf {
    /**
     * The parent entity
     */
    Class<?> entity();

    /**
     * The parent kind
     */
    String kind();

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @Documented
    @interface List {
        SpecOf[] value();
    }
}
