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

import it.smartcommunitylabdhub.commons.models.queries.EntityFilter;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.MutablePropertyValues;
import org.springframework.lang.Nullable;
import org.springframework.validation.BindingResult;
import org.springframework.validation.DataBinder;
import org.springframework.validation.Validator;

/**
 * Sets the fields of an entity filter from tool arguments, as the API binds query parameters: through the public
 * setters of the filter, with type conversion and bean validation. Only the available fields of the filter, minus
 * the excluded ones (owned by the tool, ex. project), are accepted.
 */
public final class FilterBinder {

    private FilterBinder() {}

    public static <F extends EntityFilter<?>> F bind(
        F filter,
        Map<String, Object> values,
        Set<String> excluded,
        @Nullable Validator validator
    ) {
        List<String> allowed = allowed(filter, excluded);

        List<String> unknown = values.keySet().stream().filter(k -> !allowed.contains(k)).sorted().toList();
        if (!unknown.isEmpty()) {
            throw McpToolException.invalidArgument(
                "unsupported filters: " + String.join(", ", unknown),
                null,
                "valid filters: " + String.join(", ", allowed)
            );
        }

        MutablePropertyValues pvs = new MutablePropertyValues();
        values.forEach((k, v) -> {
            if (v != null) {
                if (v instanceof Map || v instanceof Collection) {
                    throw McpToolException.invalidArgument("filter " + k + " must be a string, number or boolean");
                }
                pvs.add(k, String.valueOf(v));
            }
        });

        DataBinder binder = new DataBinder(filter, "filters");
        binder.setAllowedFields(allowed.toArray(String[]::new));
        if (validator != null) {
            binder.setValidator(validator);
        }
        binder.bind(pvs);
        if (validator != null) {
            binder.validate();
        }

        BindingResult result = binder.getBindingResult();
        if (result.hasErrors()) {
            throw McpToolException.invalidArgument("invalid filters", McpErrors.fieldErrors(result), null);
        }

        return filter;
    }

    public static List<String> allowed(EntityFilter<?> filter, Set<String> excluded) {
        return filter.fields().stream().filter(f -> !excluded.contains(f)).sorted().toList();
    }
}
