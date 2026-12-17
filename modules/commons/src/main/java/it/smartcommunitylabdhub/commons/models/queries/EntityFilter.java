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

package it.smartcommunitylabdhub.commons.models.queries;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import java.beans.PropertyDescriptor;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collection;
import org.springframework.beans.BeanUtils;

/**
 * A search request on an entity, as set by its caller: available fields, set through the public setters of the
 * implementation, and built into a {@link SearchFilter} by the implementation's own logic.
 */
public interface EntityFilter<D extends BaseDTO> {
    /**
     * The fields a caller may set on this filter, by name: the writable properties of the implementation (public
     * setters).
     */
    default Collection<String> fields() {
        return Arrays
            .stream(BeanUtils.getPropertyDescriptors(getClass()))
            .filter(pd -> pd.getWriteMethod() != null && Modifier.isPublic(pd.getWriteMethod().getModifiers()))
            .map(PropertyDescriptor::getName)
            .sorted()
            .toList();
    }

    SearchFilter<D> toSearchFilter();
}
