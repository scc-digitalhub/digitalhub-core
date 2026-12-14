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

package it.smartcommunitylabdhub.commons.utils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

public class PageUtils {

    private PageUtils() {}

    /**
     * Build the requested page out of a full in-memory collection: the content is
     * only the slice addressed by the pageable, the total is the collection size.
     * A null or unpaged pageable returns the whole collection. Sort is not applied.
     */
    public static <T> Page<T> page(Collection<T> items, Pageable pageable) {
        List<T> list = items == null ? Collections.emptyList() : new ArrayList<>(items);
        if (pageable == null || pageable.isUnpaged()) {
            return new PageImpl<>(list, pageable != null ? pageable : Pageable.unpaged(), list.size());
        }

        int from = (int) Math.min(pageable.getOffset(), list.size());
        int to = Math.min(from + pageable.getPageSize(), list.size());
        return new PageImpl<>(new ArrayList<>(list.subList(from, to)), pageable, list.size());
    }
}
