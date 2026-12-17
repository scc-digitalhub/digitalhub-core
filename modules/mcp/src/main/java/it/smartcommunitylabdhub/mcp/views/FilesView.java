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

import com.fasterxml.jackson.databind.ObjectMapper;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.files.models.FileInfo;
import it.smartcommunitylabdhub.files.models.TokenPageRequest;
import it.smartcommunitylabdhub.files.models.TokenSlice;
import it.smartcommunitylabdhub.files.service.EntityFilesService;
import it.smartcommunitylabdhub.mcp.entities.McpEntities;
import it.smartcommunitylabdhub.mcp.entities.McpEntity;
import it.smartcommunitylabdhub.mcp.tools.Cursor;
import it.smartcommunitylabdhub.mcp.tools.ToolArgs;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Slice;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

/**
 * files: {@code /{id}/files/info}, the listing of the files of an object (never their content), paged with
 * {@code limit} and {@code cursor}
 */
@Component
public class FilesView implements McpView {

    public static final int LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    private final McpEntities entities;
    private final ObjectMapper objectMapper;

    public FilesView(McpEntities entities, ObjectMapper objectMapper) {
        this.entities = entities;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return "files";
    }

    @Override
    public boolean supports(McpEntity<?> entity) {
        return entities.service(EntityFilesService.class, entity.type()) != null;
    }

    @Override
    public Object get(McpEntity<?> entity, BaseDTO dto, @Nullable String sub, ToolArgs args) throws Exception {
        McpView.noSub(name(), sub);
        EntityFilesService<?> service = entities.service(EntityFilesService.class, entity.type());

        int limit = McpView.bounded(args, "limit", LIMIT, MAX_LIMIT);
        String request = Cursor.digest(String.join("|", entity.name(), dto.getId(), name()));
        long offset = 0;
        String token = null;
        String cursor = args.string("cursor");
        if (cursor != null) {
            Cursor c = Cursor.decode(cursor, request);
            offset = c.offset();
            limit = c.limit();
            token = c.token();
        }

        //listings from status are paged by number, listings from stores continue with their token
        Slice<FileInfo> slice = service.getFileInfo(
            dto.getId(),
            new TokenPageRequest((int) (offset / limit), limit, null, token)
        );

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", objectMapper.convertValue(slice.getContent(), List.class));
        String next = slice instanceof TokenSlice<FileInfo> ts ? ts.getNextToken() : null;
        if (next != null || slice.hasNext()) {
            result.put("next_cursor", new Cursor(offset + limit, limit, request, next).encode());
        }
        return result;
    }
}
