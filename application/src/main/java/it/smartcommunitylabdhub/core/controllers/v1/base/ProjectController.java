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

package it.smartcommunitylabdhub.core.controllers.v1.base;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.smartcommunitylabdhub.authorization.model.ResourceShareEntity;
import it.smartcommunitylabdhub.authorization.services.ShareableAwareEntityService;
import it.smartcommunitylabdhub.commons.Keys;
import it.smartcommunitylabdhub.commons.exceptions.DuplicatedEntityException;
import it.smartcommunitylabdhub.commons.exceptions.NoSuchEntityException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.exceptions.SystemException;
import it.smartcommunitylabdhub.commons.models.queries.SearchFilter;
import it.smartcommunitylabdhub.commons.utils.EntityUtils;
import it.smartcommunitylabdhub.core.ApplicationKeys;
import it.smartcommunitylabdhub.core.annotations.ApiVersion;
import it.smartcommunitylabdhub.extensions.ExtensionManager;
import it.smartcommunitylabdhub.extensions.model.Extension;
import it.smartcommunitylabdhub.extensions.persistence.ExtensionBuilder;
import it.smartcommunitylabdhub.metrics.ResourceMetrics;
import it.smartcommunitylabdhub.metrics.ResourceMetricsService;
import it.smartcommunitylabdhub.projects.Project;
import it.smartcommunitylabdhub.projects.filters.ProjectEntityFilter;
import it.smartcommunitylabdhub.projects.service.ProjectManager;
import it.smartcommunitylabdhub.relationships.RelationshipDetail;
import it.smartcommunitylabdhub.relationships.RelationshipsAwareEntityService;
import jakarta.annotation.Nullable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.SortDefault;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.BindException;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ApiVersion("v1")
@RequestMapping("/projects")
@PreAuthorize("hasScope('api') and hasAuthority('ROLE_USER')")
@Validated
@Slf4j
@Tag(name = "Project base API", description = "Endpoints related to project management")
public class ProjectController {

    //project addressed by {id}: members (owner, shares) or global admin
    private static final String MEMBER_RULE =
        "hasScope('api') and (hasAuthority(#id+':ROLE_USER') or hasAuthority(#id+':ROLE_ADMIN') or hasAuthority('ROLE_ADMIN'))";
    //project addressed by {id}: project admin (owner) or global admin
    private static final String PROJECT_ADMIN_RULE =
        "hasScope('api') and (hasAuthority(#id+':ROLE_ADMIN') or hasAuthority('ROLE_ADMIN'))";

    @Autowired
    private ProjectManager projectManager;

    @Autowired
    private ShareableAwareEntityService<Project> shareService;

    @Autowired
    private RelationshipsAwareEntityService<Project> relationshipsService;

    @Autowired
    private AuditorAware<String> auditor;

    @Autowired(required = false)
    private ResourceMetricsService resourceMetricsService;

    @Autowired
    private ExtensionManager extensionManager;

    @Operation(summary = "List project", description = "Return a list of all projects")
    @GetMapping(path = "", produces = "application/json; charset=UTF-8")
    public Page<Project> getProjects(
        @ParameterObject @Valid @Nullable ProjectEntityFilter filter,
        @ParameterObject @PageableDefault(page = 0, size = ApplicationKeys.DEFAULT_PAGE_SIZE) @SortDefault.SortDefaults(
            { @SortDefault(sort = "name", direction = Direction.ASC) }
        ) Pageable pageable
    ) {
        SearchFilter<Project> sf = null;
        if (filter != null) {
            sf = filter.toSearchFilter();
        }

        //listing is open (existence is not secret): non members get the project without spec and status.
        //content is redacted in place, so the page and its counts stay exact
        //read from the context: the anonymous user of open mode is not passed as a parameter
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        Page<Project> result = projectManager
            .searchProjects(pageable, sf)
            .map(p ->
                (auth == null ||
                    auth
                        .getAuthorities()
                        .stream()
                        .map(GrantedAuthority::getAuthority)
                        .noneMatch(
                            a ->
                                "ROLE_ADMIN".equals(a) ||
                                (p.getId() + ":ROLE_USER").equals(a) ||
                                (p.getId() + ":ROLE_ADMIN").equals(a)
                        ))
                    ? (Project.builder()
                              .id(p.getId())
                              .name(p.getName())
                              .user(p.getUser())
                              .metadata(p.getMetadata())
                              .build())
                    : p
            );

        if (log.isTraceEnabled()) {
            log.trace("Search result: {}", result.getContent());
        }

        return result;
    }

    @Operation(summary = "Create project", description = "Create an project and return")
    @PostMapping(
        value = "",
        consumes = { MediaType.APPLICATION_JSON_VALUE, "application/x-yaml" },
        produces = "application/json; charset=UTF-8"
    )
    public Project createProject(@RequestBody @Valid @NotNull Project dto)
        throws DuplicatedEntityException, IllegalArgumentException, SystemException, BindException {
        return projectManager.createProject(dto);
    }

    @Operation(summary = "Get an project by id", description = "Return an project")
    @GetMapping(path = "/{id}", produces = "application/json; charset=UTF-8")
    @PreAuthorize(MEMBER_RULE)
    public Project getProject(@PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id)
        throws NoSuchEntityException {
        return projectManager.getProject(id);
    }

    @Operation(summary = "Update specific project", description = "Update and return the project")
    @PutMapping(
        path = "/{id}",
        consumes = { MediaType.APPLICATION_JSON_VALUE, "application/x-yaml" },
        produces = "application/json; charset=UTF-8"
    )
    @PreAuthorize(PROJECT_ADMIN_RULE)
    public Project updateProject(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @RequestBody @Valid @NotNull Project dto
    ) throws NoSuchEntityException, IllegalArgumentException, SystemException, BindException {
        return projectManager.updateProject(id, dto);
    }

    @Operation(summary = "Delete a project", description = "Delete a specific project, with everything it contains")
    @DeleteMapping(path = "/{id}")
    @PreAuthorize(PROJECT_ADMIN_RULE)
    public void deleteProject(@PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id) {
        projectManager.deleteProject(id);
    }

    @Operation(summary = "Share a project with a user", description = "Share project")
    @PostMapping(path = "/{id}/share", produces = "application/json; charset=UTF-8")
    @PreAuthorize(PROJECT_ADMIN_RULE)
    public ResourceShareEntity shareProject(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @RequestParam @Valid @NotNull String user
    ) throws NoSuchEntityException {
        //sanity check: user should be distinct
        String curUser = auditor
            .getCurrentAuditor()
            .orElseThrow(() -> new InsufficientAuthenticationException("missing valid authentication"));

        if (curUser.equals(user)) {
            throw new IllegalArgumentException("user should be distinct from current auth");
        }

        return shareService.share(id, user);
    }

    @Operation(summary = "List project shares", description = "Share project")
    @GetMapping(path = "/{id}/share", produces = "application/json; charset=UTF-8")
    @PreAuthorize(PROJECT_ADMIN_RULE)
    public List<ResourceShareEntity> shares(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id
    ) throws NoSuchEntityException {
        return shareService.listSharesById(id);
    }

    @Operation(summary = "Revoke a share with a user", description = "Revoke sharing project")
    @DeleteMapping(path = "/{id}/share", produces = "application/json; charset=UTF-8")
    @PreAuthorize(PROJECT_ADMIN_RULE)
    public void revokeShare(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @RequestParam(name = "id") @Valid @NotNull String shareId
    ) throws NoSuchEntityException {
        shareService.revoke(id, shareId);
    }

    @Operation(summary = "Get relationships info for a given entity, if available")
    @GetMapping(path = "/{id}/relationships", produces = "application/json; charset=UTF-8")
    @PreAuthorize(MEMBER_RULE)
    public List<RelationshipDetail> getRelationshipsById(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id
    ) throws NoSuchEntityException {
        return relationshipsService.getRelationships(id);
    }

    @Operation(summary = "Get project metrics", description = "Get metrics for a project")
    @GetMapping(path = "/{id}/resource_metrics", produces = "application/json; charset=UTF-8")
    @PreAuthorize(MEMBER_RULE)
    public ResourceMetrics getMetrics(@PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id)
        throws NoSuchEntityException, StoreException {
        if (resourceMetricsService == null) {
            throw new StoreException("metrics service not available");
        }
        return resourceMetricsService.getResourceMetricsByProject(id);
    }

    /*
     * Extensions
     */

    @Operation(summary = "Get extensions for a given entity, if available")
    @GetMapping(path = "/{id}/extensions", produces = "application/json; charset=UTF-8")
    @PreAuthorize(MEMBER_RULE)
    public List<Extension> getExtensionsById(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id
    ) throws NoSuchEntityException {
        Project project = projectManager.getProject(id);
        return extensionManager.listExtensionsByParent(ExtensionBuilder.from(project).getParent());
    }

    @Operation(summary = "Store extensions for a given entity, if available")
    @PutMapping(path = "/{id}/extensions", produces = "application/json; charset=UTF-8")
    @PreAuthorize(MEMBER_RULE)
    public List<Extension> storeExtensionsById(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @RequestBody List<Extension> extensions
    ) throws NoSuchEntityException, IllegalArgumentException, SystemException, BindException {
        Project project = projectManager.getProject(id);

        if (extensions != null) {
            //enforce parent+project
            String parent = ExtensionBuilder.from(project).getParent();
            List<Extension> previous = extensionManager.listExtensionsByParent(parent);
            List<Extension> updated = new ArrayList<>();

            //update or create as defined
            for (Extension ext : extensions) {
                ext.setParent(parent);
                ext.setProject(project.getId());
                ext.setEntity(EntityUtils.getEntityName(Project.class));
                Extension e = extensionManager.createOrUpdateExtension(ext);
                updated.add(e);
            }

            //delete removed
            List<Extension> toDelete = previous
                .stream()
                .filter(e -> updated.stream().noneMatch(u -> u.getId().equals(e.getId())))
                .toList();
            for (Extension ext : toDelete) {
                extensionManager.deleteExtension(ext.getId());
            }
        }
        return extensionManager.listExtensionsByParent(ExtensionBuilder.from(project).getParent());
    }

    @Operation(summary = "Create extensions for a given entity, if available")
    @PostMapping(path = "/{id}/extensions", produces = "application/json; charset=UTF-8")
    @PreAuthorize(MEMBER_RULE)
    public Extension createExtensionsById(
        @PathVariable @Valid @NotNull @Pattern(regexp = Keys.SLUG_PATTERN) String id,
        @RequestBody @Valid @NotNull Extension extension
    ) throws NoSuchEntityException, IllegalArgumentException, SystemException, BindException {
        Project project = projectManager.getProject(id);

        //enforce parent+project
        String parent = ExtensionBuilder.from(project).getParent();

        //update or create as defined
        extension.setParent(parent);
        extension.setProject(project.getId());
        extension.setEntity(EntityUtils.getEntityName(Project.class));
        return extensionManager.createOrUpdateExtension(extension);
    }
}
