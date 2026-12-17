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

package it.smartcommunitylabdhub.mcp.views;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.logs.Log;
import it.smartcommunitylabdhub.logs.LogService;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import it.smartcommunitylabdhub.mcp.tools.ToolArgs;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

/**
 * logs: {@code /runs/{id}/logs}, the last {@code tail} lines of each log of a run as plain text, within a byte budget
 * for the whole response; {@code truncated} tells when lines were left out
 */
@Component
public class LogsView implements McpView {

    public static final int TAIL = 200;
    public static final int MAX_TAIL = 2000;
    public static final int BYTES = 48 * 1024;

    private static final String RUN = "run";

    private final McpEntities entities;

    public LogsView(McpEntities entities) {
        this.entities = entities;
    }

    @Override
    public String name() {
        return "logs";
    }

    @Override
    public boolean supports(McpEntity<?> entity) {
        return RUN.equals(entity.name()) && entities.service(LogService.class) != null;
    }

    @Override
    public Object get(McpEntity<?> entity, BaseDTO dto, @Nullable String sub, ToolArgs args) throws Exception {
        McpView.noSub(name(), sub);
        int tail = McpView.bounded(args, "tail", TAIL, MAX_TAIL);
        List<Log> logs = entities.service(LogService.class).getLogsByRunId(dto.getId());

        int budget = BYTES;
        List<Map<String, Object>> items = new ArrayList<>();
        for (Log log : logs) {
            Tail t = tail(log.getContent(), tail, budget);
            budget -= t.bytes();

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", log.getId());
            item.put("metadata", log.getMetadata());
            //the container the log comes from, ex. init or main
            item.put("extensions", log.getExtensions());
            item.put("content", t.content());
            item.put("lines", t.lines());
            item.put("truncated", t.truncated());
            items.add(item);
        }

        return Map.of("items", items);
    }

    /**
     * The last lines of a text, at most {@code max} lines and {@code budget} bytes
     */
    static Tail tail(@Nullable String text, int max, int budget) {
        if (text == null || text.isEmpty()) {
            return new Tail("", 0, 0, false);
        }

        String[] all = text.split("\n", -1);
        int end = all.length;
        //a trailing newline is not a line
        if (end > 0 && all[end - 1].isEmpty()) {
            end--;
        }

        int start = end;
        int bytes = 0;
        while (start > 0 && end - start < max) {
            int length = all[start - 1].getBytes(StandardCharsets.UTF_8).length + 1;
            if (bytes + length > budget) {
                break;
            }
            bytes += length;
            start--;
        }

        String content = String.join("\n", List.of(all).subList(start, end));
        return new Tail(content, end - start, bytes, start > 0);
    }

    record Tail(String content, int lines, int bytes, boolean truncated) {}
}
