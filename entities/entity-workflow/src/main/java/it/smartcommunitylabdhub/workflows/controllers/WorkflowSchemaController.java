package it.smartcommunitylabdhub.workflows.controllers;

import io.swagger.v3.oas.annotations.tags.Tag;
import it.smartcommunitylabdhub.core.controllers.BaseSchemaAwareEntityController;
import it.smartcommunitylabdhub.workflows.Workflow;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workflows")
@PreAuthorize("hasScope('api') and hasAuthority('ROLE_USER')")
@Validated
@Slf4j
@Tag(name = "Workflow extensible context API", description = "Endpoints related to workflows management in project")
public class WorkflowSchemaController extends BaseSchemaAwareEntityController<Workflow> {}
