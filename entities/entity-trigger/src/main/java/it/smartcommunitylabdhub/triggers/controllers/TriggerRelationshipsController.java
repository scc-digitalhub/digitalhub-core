package it.smartcommunitylabdhub.triggers.controllers;

import io.swagger.v3.oas.annotations.tags.Tag;
import it.smartcommunitylabdhub.relationships.controllers.BaseRelationshipsAwareEntityController;
import it.smartcommunitylabdhub.triggers.Trigger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/-/{project}/triggers")
@PreAuthorize(
    "hasScope('api') and (hasAuthority(#project+':ROLE_USER') or hasAuthority(#project+':ROLE_ADMIN') or hasAuthority('ROLE_ADMIN'))"
)
@Validated
@Slf4j
@Tag(name = "Trigger extensible context API", description = "Endpoints related to trigger management in project")
public class TriggerRelationshipsController extends BaseRelationshipsAwareEntityController<Trigger> {}
