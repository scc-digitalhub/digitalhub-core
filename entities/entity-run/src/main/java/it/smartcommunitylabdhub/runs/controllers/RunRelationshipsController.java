package it.smartcommunitylabdhub.runs.controllers;

import io.swagger.v3.oas.annotations.tags.Tag;
import it.smartcommunitylabdhub.relationships.controllers.BaseRelationshipsAwareEntityController;
import it.smartcommunitylabdhub.runs.Run;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/-/{project}/runs")
@PreAuthorize(
    "hasScope('api') and (hasAuthority(#project+':ROLE_USER') or hasAuthority(#project+':ROLE_ADMIN') or hasAuthority('ROLE_ADMIN'))"
)
@Validated
@Slf4j
@Tag(name = "Run extensible context API", description = "Endpoints related to runs management in project")
public class RunRelationshipsController extends BaseRelationshipsAwareEntityController<Run> {}
