package it.smartcommunitylabdhub.runs.controllers;

import io.swagger.v3.oas.annotations.tags.Tag;
import it.smartcommunitylabdhub.core.controllers.BaseSchemaAwareEntityController;
import it.smartcommunitylabdhub.runs.Run;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/runs")
@PreAuthorize("hasScope('api') and hasAuthority('ROLE_USER')")
@Validated
@Slf4j
@Tag(name = "Run extensible context API", description = "Endpoints related to runs management in project")
public class RunSchemaController extends BaseSchemaAwareEntityController<Run> {}
