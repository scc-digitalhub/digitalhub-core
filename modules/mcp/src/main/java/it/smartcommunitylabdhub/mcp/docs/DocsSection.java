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
 * A section of a page, from a heading of level 1 to 3 to the next heading of the same or a higher level; the text
 * before the first heading is a section too, with the page id as id and no heading.
 *
 * @param id {@code <page id>#<anchor>}, or the page id for the text before the first heading
 * @param anchor the MkDocs toc anchor of the heading
 * @param level heading level, 0 for the text before the first heading
 * @param trail the headings from the top of the page down to this one
 * @param markdown the section with its subsections, plus the footnote definitions it references
 * @param text the own text of the section, without its heading, up to the next section: what is searched
 * @param subsections ids of the sections within this one
 */
public record DocsSection(
    String id,
    @Nullable String anchor,
    int level,
    List<String> trail,
    String markdown,
    String text,
    List<String> subsections
) {}
