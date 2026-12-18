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

package it.smartcommunitylabdhub.mcp.docs;

import java.util.List;
import org.springframework.lang.Nullable;

/**
 * A page of the docs: an OKF concept, front matter fields and its Markdown without front matter, links rewritten to
 * page ids. Sections in document order, the text before the first heading first (when there is any).
 */
public record DocsPage(
    String id,
    String type,
    String title,
    @Nullable String description,
    List<String> tags,
    @Nullable String status,
    String markdown,
    List<DocsSection> sections
) {
    public static final String STABLE = "stable";
    public static final String DEPRECATED = "deprecated";

    /**
     * The status when it is not stable (absent = stable)
     */
    @Nullable
    public String unstable() {
        return status == null || STABLE.equals(status) ? null : status;
    }
}
