/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.user;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import it.smartcommunitylabdhub.artifacts.Artifact;
import it.smartcommunitylabdhub.authorization.model.PersonalAccessToken;
import it.smartcommunitylabdhub.authorization.model.RefreshToken;
import it.smartcommunitylabdhub.authorization.model.ResourceShareEntity;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.repositories.UserRepository;
import it.smartcommunitylabdhub.authorization.services.JwtTokenService;
import it.smartcommunitylabdhub.authorization.services.ResourceSharingService;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.exceptions.SystemException;
import it.smartcommunitylabdhub.commons.services.EntityService;
import it.smartcommunitylabdhub.projects.Project;
import it.smartcommunitylabdhub.tasks.Task;
import it.smartcommunitylabdhub.tasks.TaskService;
import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * User delete removes all and only the content owned by the user: owned projects as a whole, owned
 * objects in other projects one by one, shares, and tokens last, even when something failed
 */
class MyUserManagerTest {

    private static final String USER = "alice";

    private EntityService<Project> projectService;
    private EntityService<Artifact> artifactService;
    private TaskService taskService;
    private ResourceSharingService sharingService;
    private JwtTokenService jwtTokenService;
    private UserRepository userRepository;

    private MyUserManager manager;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        projectService = mock(EntityService.class);
        artifactService = mock(EntityService.class);
        taskService = mock(TaskService.class);
        sharingService = mock(ResourceSharingService.class);
        jwtTokenService = mock(JwtTokenService.class);
        userRepository = mock(UserRepository.class);

        doReturn(Project.class).when(projectService).getType();
        doReturn(Artifact.class).when(artifactService).getType();

        //owned: p1 (to delete), p2 (already being deleted)
        when(projectService.listByUser(USER)).thenReturn(
            List.of(project("p1", "CREATED"), project("p2", "DELETING"))
        );

        //owned objects: in an owned project, in another project, in another project being deleted
        when(artifactService.listByUser(USER)).thenReturn(
            List.of(
                artifact("a1", "p1", "CREATED"),
                artifact("a2", "other", "CREATED"),
                artifact("a3", "other", "DELETING")
            )
        );

        when(taskService.listTasksByUser(USER)).thenReturn(List.of(task("t1", "p1"), task("t2", "other")));

        when(sharingService.listByUser(USER)).thenReturn(List.of(share("s1")));
        when(sharingService.listByOwner(USER)).thenReturn(List.of(share("s2")));

        when(jwtTokenService.findRefreshTokens(USER)).thenReturn(List.of(RefreshToken.builder().id("rt1").build()));
        when(jwtTokenService.findPersonalAccessTokens(USER)).thenReturn(
            List.of(PersonalAccessToken.builder().id("pat1").build())
        );

        UserProjectsFinalizer projects = new UserProjectsFinalizer();
        ReflectionTestUtils.setField(projects, "projectService", projectService);

        UserEntitiesFinalizer entities = new UserEntitiesFinalizer();
        ReflectionTestUtils.setField(entities, "projectService", projectService);
        entities.setEntityServices(List.of(projectService, artifactService));
        entities.setTaskService(taskService);

        UserSharesFinalizer shares = new UserSharesFinalizer();
        ReflectionTestUtils.setField(shares, "sharingService", sharingService);

        UserRecordFinalizer record = new UserRecordFinalizer();
        record.setUserRepository(userRepository);

        UserTokensFinalizer tokens = new UserTokensFinalizer();
        tokens.setJwtTokenService(jwtTokenService);

        manager = new MyUserManager();
        manager.setFinalizers(List.of(projects, entities, shares, record, tokens));

        SecurityContextHolder.getContext()
            .setAuthentication(new UserAuthentication(USER, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void deleteRemovesAllAndOnlyOwnedContentWithTokensLast() throws Exception {
        manager.deleteMyUser();

        InOrder order = inOrder(
            projectService,
            artifactService,
            taskService,
            sharingService,
            userRepository,
            jwtTokenService
        );
        order.verify(projectService).delete("p1");
        order.verify(artifactService).delete("a2");
        order.verify(taskService).deleteTask("t2");
        order.verify(sharingService).revoke("s1");
        order.verify(sharingService).revoke("s2");
        //the user record (roles, attributes) right before tokens
        order.verify(userRepository).delete(USER);
        order.verify(jwtTokenService).deleteRefreshToken(USER, "rt1");
        order.verify(jwtTokenService).deletePersonalAccessToken(USER, "pat1");

        //projects already being deleted are left to their flow
        verify(projectService, never()).delete("p2");
        //content of owned projects goes with the project
        verify(artifactService, never()).delete("a1");
        verify(taskService, never()).deleteTask("t1");
        //objects already being deleted are left to their flow
        verify(artifactService, never()).delete("a3");
    }

    @Test
    void failuresDoNotStopTheOthersAndAreReportedAtTheEnd() throws Exception {
        when(projectService.delete("p1")).thenThrow(new StoreException("boom"));

        assertThatThrownBy(() -> manager.deleteMyUser()).isInstanceOf(SystemException.class).hasMessageContaining("p1");

        //everything else still runs, tokens included
        verify(artifactService).delete("a2");
        verify(taskService).deleteTask("t2");
        verify(sharingService).revoke("s1");
        verify(sharingService).revoke("s2");
        verify(userRepository).delete(USER);
        verify(jwtTokenService).deleteRefreshToken(USER, "rt1");
        verify(jwtTokenService).deletePersonalAccessToken(USER, "pat1");
    }

    private static Map<String, Serializable> status(String state) {
        return new HashMap<>(Map.of("state", state));
    }

    private static Project project(String id, String state) {
        return Project.builder().id(id).name(id).user(USER).status(status(state)).build();
    }

    private static Artifact artifact(String id, String project, String state) {
        return Artifact.builder()
            .id(id)
            .name(id)
            .kind("artifact")
            .project(project)
            .user(USER)
            .status(status(state))
            .build();
    }

    private static Task task(String id, String project) {
        return Task.builder().id(id).kind("task").project(project).user(USER).build();
    }

    private static ResourceShareEntity share(String id) {
        ResourceShareEntity share = new ResourceShareEntity();
        share.setId(id);
        return share;
    }
}
