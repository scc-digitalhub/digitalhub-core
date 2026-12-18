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

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import it.smartcommunitylabdhub.mcp.docs.Docs;
import it.smartcommunitylabdhub.mcp.docs.DocsPage;
import it.smartcommunitylabdhub.mcp.docs.DocsParser;
import it.smartcommunitylabdhub.mcp.docs.DocsSection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * docs_get(id?): the platform docs (of this core version). Without id the catalog, the pages grouped by type; with a
 * page id the page as Markdown; with {@code <page id>#<anchor>} that section, its subsections included. A page or
 * section over {@link #SIZE_CAP} comes back as its outline. Registered only when the docs are built into the jar.
 */
@Component
public class DocsGetTool implements McpTool {

    static final int SIZE_CAP = 48 * 1024;
    static final String HINT = "docs_search, or docs_get() lists the pages";

    private static final String INPUT_SCHEMA = """
        {
          "type": "object",
          "properties": {
            "id": { "type": "string", "description": "A page id (ex. runtimes/vllmserve) or a section id (ex. runtimes/vllmserve#gpu-or-cpu), as docs_search and the links in pages give them; without id the list of pages" }
          },
          "additionalProperties": false
        }
        """;

    private final Docs docs;

    public DocsGetTool(Docs docs) {
        this.docs = docs;
    }

    @Override
    public boolean enabled() {
        return docs.present();
    }

    @Override
    public McpSchema.Tool definition(McpJsonMapper jsonMapper) {
        return McpSchema.Tool
            .builder()
            .name("docs_get")
            .description(
                "Read the platform documentation: without id the list of pages, with a page or page#section id " +
                "its Markdown."
            )
            .inputSchema(jsonMapper, INPUT_SCHEMA)
            .annotations(McpTool.readOnly())
            .build();
    }

    @Override
    public Object call(Map<String, Object> arguments) {
        ToolArgs args = new ToolArgs(arguments);
        String id = args.string("id");
        if (id == null) {
            return catalog();
        }

        //as links in pages may give it: a leading slash, a .md extension
        String value = id.strip();
        if (value.startsWith("/")) {
            value = value.substring(1);
        }
        int hash = value.indexOf('#');
        String pageId = DocsParser.pageId(hash >= 0 ? value.substring(0, hash) : value);
        String anchor = hash >= 0 ? value.substring(hash + 1) : "";

        DocsPage page = docs.page(pageId);
        if (page != null && anchor.isEmpty()) {
            return page(page);
        }
        Docs.Located located = docs.section(pageId + "#" + anchor);
        if (located != null) {
            return section(located);
        }
        throw new McpToolException(McpToolException.NOT_FOUND, "no docs page or section " + id, null, HINT);
    }

    private Map<String, Object> catalog() {
        Map<String, List<Map<String, Object>>> byType = new LinkedHashMap<>();
        for (String type : docs.types()) {
            byType.put(type, new ArrayList<>());
        }
        for (DocsPage page : docs.pages()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", page.id());
            item.put("title", page.title());
            if (page.description() != null) {
                item.put("description", page.description());
            }
            if (page.unstable() != null) {
                item.put("status", page.unstable());
            }
            byType.get(page.type()).add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pages", byType);
        result.put("version", docs.version());
        return result;
    }

    private Map<String, Object> page(DocsPage page) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", page.id());
        result.put("type", page.type());
        result.put("title", page.title());
        if (page.description() != null) {
            result.put("description", page.description());
        }
        if (!page.tags().isEmpty()) {
            result.put("tags", page.tags());
        }
        if (page.status() != null) {
            result.put("status", page.status());
        }
        result.put(
            "sections",
            page
                .sections()
                .stream()
                .filter(s -> s.anchor() != null)
                .map(DocsSection::id)
                .toList()
        );
        content(result, page.markdown());
        result.put("version", docs.version());
        return result;
    }

    private Map<String, Object> section(Docs.Located located) {
        DocsPage page = located.page();
        DocsSection section = located.section();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", section.id());
        result.put("page", page.id());
        result.put("type", page.type());
        result.put("title", page.title());
        List<String> trail = new ArrayList<>();
        trail.add(page.title());
        trail.addAll(section.trail());
        result.put("section", String.join(" › ", trail));
        if (page.status() != null) {
            result.put("status", page.status());
        }
        if (!section.subsections().isEmpty()) {
            result.put("sections", section.subsections());
        }
        content(result, section.markdown());
        result.put("version", docs.version());
        return result;
    }

    /*
     * The Markdown, or the outline alone (sections) past the size cap
     */
    private static void content(Map<String, Object> result, String markdown) {
        if (markdown.getBytes(StandardCharsets.UTF_8).length <= SIZE_CAP) {
            result.put("markdown", markdown);
        } else {
            result.put("truncated", true);
        }
    }
}
