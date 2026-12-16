/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.artifacts.controllers;

import io.swagger.v3.oas.annotations.tags.Tag;
import it.smartcommunitylabdhub.artifacts.Artifact;
import it.smartcommunitylabdhub.extensions.controller.BaseExtensibleEntityFilesController;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/-/{project}/artifacts")
@PreAuthorize(
    "hasScope('api') and (hasAuthority(#project+':ROLE_USER') or hasAuthority(#project+':ROLE_ADMIN') or hasAuthority('ROLE_ADMIN'))"
)
@Validated
@Slf4j
@Tag(name = "Artifact extensible files context API", description = "Endpoints related to artifacts extension files in project")
public class ArtifactExtensibleFilesContextController extends BaseExtensibleEntityFilesController<Artifact> {}
