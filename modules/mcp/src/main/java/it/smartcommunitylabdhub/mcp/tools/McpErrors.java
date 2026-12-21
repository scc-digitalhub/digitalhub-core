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

import com.fasterxml.jackson.databind.JsonMappingException;
import it.smartcommunitylabdhub.commons.exceptions.DuplicatedEntityException;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.fsm.exceptions.InvalidTransitionException;
import it.smartcommunitylabdhub.lifecycle.locks.EntityLockException;
import jakarta.validation.ConstraintViolationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.Errors;

/**
 * Maps failures of a tool call to the MCP error shape {@code {error, message, details?, hint?, retryable}}. Nothing
 * internal leaks: unknown failures are {@code internal} with a correlation id, also logged.
 */
@Slf4j
public final class McpErrors {

    private McpErrors() {}

    public static McpToolException map(Throwable e) {
        if (e instanceof McpToolException te) {
            return te;
        }
        if (e instanceof NoSuchEntityException nse) {
            //what was missing, only when the thrower knows it (may be a referenced object, not the one addressed)
            Map<String, String> details = null;
            if (nse.getEntity() != null && nse.getId() != null) {
                details = Map.of("entity", nse.getEntity(), "id", nse.getId());
            }
            return new McpToolException(
                McpToolException.NOT_FOUND,
                "not found",
                details,
                "list with filters to find the object; on non versioned entities use the id"
            );
        }
        if (e instanceof BindingResult br) {
            return new McpToolException(McpToolException.INVALID_SPEC, "invalid spec", fieldErrors(br), "describe");
        }
        if (e instanceof ConstraintViolationException cve) {
            List<Map<String, String>> details = cve
                .getConstraintViolations()
                .stream()
                .map(v -> Map.of("path", String.valueOf(v.getPropertyPath()), "message", v.getMessage()))
                .toList();
            return new McpToolException(McpToolException.INVALID_SPEC, "invalid spec", details, "describe");
        }
        if (e instanceof DuplicatedEntityException) {
            return new McpToolException(
                McpToolException.DUPLICATE,
                "duplicated object",
                null,
                "get by name, or use another name"
            );
        }
        if (e instanceof InvalidTransitionException ite) {
            return new McpToolException(McpToolException.INVALID_TRANSITION, ite.getMessage(), null, "describe");
        }
        if (e instanceof AccessDeniedException) {
            return new McpToolException(McpToolException.FORBIDDEN, "access denied");
        }
        if (e instanceof RejectedExecutionException) {
            //the transition never started: nothing written
            return new McpToolException(McpToolException.BUSY, "too many operations, retry later", null, null, true);
        }
        if (e instanceof EntityLockException) {
            return new McpToolException(McpToolException.BUSY, "object busy, retry later", null, null, true);
        }
        JsonMappingException jme = mappingCause(e);
        if (jme != null) {
            //never the mapper message: it names internal types
            String path = path(jme);
            return new McpToolException(
                McpToolException.INVALID_SPEC,
                "invalid object",
                path.isEmpty() ? null : List.of(Map.of("path", path, "message", "invalid value")),
                "describe"
            );
        }
        if (e instanceof IllegalArgumentException || e instanceof UnsupportedOperationException) {
            //messages written for api clients
            return McpToolException.invalidArgument(e.getMessage() != null ? e.getMessage() : "invalid argument");
        }

        String id = UUID.randomUUID().toString();
        log.error("mcp tool error {}: {}", id, e.getMessage(), e);
        return new McpToolException(McpToolException.INTERNAL, "internal error", Map.of("correlation_id", id), null);
    }

    /**
     * The JSON mapping failure behind a conversion (ex. {@code ObjectMapper.convertValue}), if any
     */
    private static JsonMappingException mappingCause(Throwable e) {
        for (Throwable t = e; t != null && t.getCause() != t; t = t.getCause()) {
            if (t instanceof JsonMappingException jme) {
                return jme;
            }
        }
        return null;
    }

    /**
     * Path of the field as the caller wrote it (ex. metadata.labels), without internal types
     */
    static String path(JsonMappingException e) {
        return e
            .getPath()
            .stream()
            .map(r -> r.getFieldName() != null ? r.getFieldName() : String.valueOf(r.getIndex()))
            .collect(Collectors.joining("."));
    }

    public static Map<String, Object> payload(McpToolException e) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("error", e.getError());
        map.put("message", e.getMessage());
        if (e.getDetails() != null) {
            map.put("details", e.getDetails());
        }
        if (e.getHint() != null) {
            map.put("hint", e.getHint());
        }
        map.put("retryable", e.isRetryable());
        return map;
    }

    public static List<Map<String, String>> fieldErrors(Errors errors) {
        return errors
            .getFieldErrors()
            .stream()
            .map(fe ->
                Map.of(
                    "path",
                    fe.getField(),
                    "message",
                    fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "invalid value"
                )
            )
            .toList();
    }
}
