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

package it.smartcommunitylabdhub.core.controllers.v1.context;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.schemas.Schema;
import it.smartcommunitylabdhub.commons.services.SchemaService;
import it.smartcommunitylabdhub.commons.utils.EntityUtils;
import it.smartcommunitylabdhub.core.annotations.ApiVersion;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/-/{project}/schemas")
@ApiVersion("v1")
@Validated
@Tag(name = "Schema context API", description = "Endpoints related to spec schemas")
public class SchemaContextController {

    private Map<String, SchemaService<?>> services;

    @Autowired
    public void setServices(List<SchemaService<?>> services) {
        this.services =
            services
                .stream()
                .collect(
                    Collectors.toMap(
                        r -> {
                            if (BaseDTO.class.isAssignableFrom(r.getType())) {
                                return EntityUtils.getEntityName((Class<? extends BaseDTO>) r.getType()).toLowerCase();
                            }

                            return r.getType().getSimpleName().toLowerCase();
                        },
                        r -> r
                    )
                );
    }

    @Operation(
        summary = "List entity schemas",
        description = "Return a list of all the spec schemas available for the given entity"
    )
    @GetMapping(path = "/{entity}")
    public ResponseEntity<Page<Schema>> listProjectSchemas(
        @PathVariable @Valid @NotNull String project,
        @PathVariable @Valid @NotNull String entity,
        @Parameter(description = "Only kinds declaring this parent, as <entity>:<kind> (ex. FUNCTION:python)") @RequestParam(
            required = false
        ) Optional<String> of,
        Pageable pageable
    ) {
        SchemaService<?> service = services.get(entity);
        if (service == null) {
            return ResponseEntity.notFound().build();
        }
        Collection<Schema> schemas;
        if (of.isPresent()) {
            schemas = service.listSchemas(Schema.Of.parse(of.get()));
        } else {
            schemas = service.listSchemas();
        }
        PageImpl<Schema> page = new PageImpl<>(new ArrayList<>(schemas), pageable, schemas.size());

        return ResponseEntity.ok(page);
    }

    @GetMapping(path = "/{entity}/{kind}", produces = "application/json; charset=UTF-8")
    public ResponseEntity<Schema> getProjectSchema(
        @PathVariable @Valid @NotNull String project,
        @PathVariable @Valid @NotNull String entity,
        @PathVariable @NotBlank String kind
    ) {
        SchemaService<?> service = services.get(entity);
        if (service == null) {
            return ResponseEntity.notFound().build();
        }
        Schema schema = service.getSchema(kind);

        return ResponseEntity.ok(schema);
    }
}
