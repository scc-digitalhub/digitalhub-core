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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * docs_search(query, type?, limit?): the sections of the platform docs (of this core version) best matching a plain
 * text query, to read with docs_get. Registered only when the docs are built into the jar.
 */
@Component
public class DocsSearchTool implements McpTool {

    static final int LIMIT = 5;
    static final int MAX_LIMIT = 20;
    static final int SNIPPET = 300;

    private static final String INPUT_SCHEMA = """
        {
          "type": "object",
          "properties": {
            "query": { "type": "string", "description": "What to find, in plain words, ex. serve an LLM from Hugging Face with vLLM" },
            "type": { "type": "string", "description": "Only pages of this type, ex. entity, runtime (docs_get() lists the pages by type)" },
            "limit": { "type": "integer", "minimum": 1, "description": "Max sections: 5 (max 20)" }
          },
          "required": ["query"],
          "additionalProperties": false
        }
        """;

    private final Docs docs;

    public DocsSearchTool(Docs docs) {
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
            .name("docs_search")
            .description(
                "Search the platform documentation of this core version; returns sections to read with docs_get."
            )
            .inputSchema(jsonMapper, INPUT_SCHEMA)
            .annotations(McpTool.readOnly())
            .build();
    }

    @Override
    public Object call(Map<String, Object> arguments) {
        ToolArgs args = new ToolArgs(arguments);
        String query = args.requiredString("query");
        String type = args.string("type");
        if (type != null && !docs.types().contains(type)) {
            throw McpToolException.invalidArgument(
                "no docs page of type " + type,
                Map.of("types", docs.types()),
                "docs_get() lists the pages by type"
            );
        }
        if (!docs.searchable(query)) {
            throw McpToolException.invalidArgument("query has no terms to search: use words of the topic");
        }
        Integer requested = args.integer("limit");
        if (requested != null && requested < 1) {
            throw McpToolException.invalidArgument("limit must be positive");
        }
        int limit = Math.min(requested != null ? requested : LIMIT, MAX_LIMIT);

        List<Map<String, Object>> items = new ArrayList<>();
        for (Docs.Located hit : docs.search(query, type, limit)) {
            DocsPage page = hit.page();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", hit.section().id());
            item.put("page", page.id());
            item.put("type", page.type());
            item.put("title", page.title());
            List<String> trail = new ArrayList<>();
            trail.add(page.title());
            trail.addAll(hit.section().trail());
            item.put("section", String.join(" › ", trail));
            item.put("snippet", snippet(hit.section().text()));
            if (page.unstable() != null) {
                item.put("status", page.unstable());
            }
            items.add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("version", docs.version());
        return result;
    }

    /**
     * The start of a section as one line of text, cut on a word
     */
    static String snippet(String markdown) {
        //code fence markers and table rules are no text
        String text = DocsParser
            .plain(markdown)
            .replaceAll("(?m)^\\s*(```|~~~)\\S*\\s*$|^[\\s|:-]+$", " ")
            .replaceAll("\\s+", " ")
            .strip();
        if (text.length() <= SNIPPET) {
            return text;
        }
        int cut = text.lastIndexOf(' ', SNIPPET);
        return text.substring(0, cut > SNIPPET / 2 ? cut : SNIPPET) + "…";
    }
}
