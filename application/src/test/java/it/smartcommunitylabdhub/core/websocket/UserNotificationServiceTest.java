// SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

package it.smartcommunitylabdhub.core.websocket;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import it.smartcommunitylabdhub.artifacts.Artifact;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.components.websocket.UserNotification;
import it.smartcommunitylabdhub.components.websocket.UserNotificationService;
import it.smartcommunitylabdhub.projects.Project;
import java.io.Serializable;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;

class UserNotificationServiceTest {

    private final SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
    private final UserNotificationService service = new UserNotificationService(template);

    private static <T extends BaseDTO> UserNotification<T> notification(T dto) {
        return UserNotification.<T>builder().dto(dto).build();
    }

    @Test
    void broadcastsGoToTheProjectChannels() {
        UserNotification<Artifact> n = notification(Artifact.builder().id("a1").project("p1").kind("artifact").build());

        service.broadcast(n);

        verify(template).convertAndSend("/notifications/p1/artifacts/a1", n);
        verify(template).convertAndSend("/notifications/p1/artifacts", n);
        verifyNoMoreInteractions(template);
    }

    @Test
    void projectsAreScopedToThemselves() {
        Project project = Project.builder().id("p1").name("p1").build();
        UserNotification<Project> n = notification(project);

        service.broadcast(n);

        verify(template).convertAndSend("/notifications/p1/projects/p1", n);
        verify(template).convertAndSend("/notifications/p1/projects", n);
        verifyNoMoreInteractions(template);
    }

    @Test
    void broadcastsWithoutProjectAreDropped() {
        service.broadcast(notification(Artifact.builder().id("a1").kind("artifact").build()));

        verify(template, never()).convertAndSend(anyString(), any(Serializable.class));
    }

    @Test
    void userNotificationsKeepTheUserDestination() {
        Artifact dto = Artifact.builder().id("a1").project("p1").kind("artifact").build();
        UserNotification<Artifact> n = UserNotification.<Artifact>builder().user("alice").dto(dto).build();

        service.notifyUser(n);

        verify(template).convertAndSendToUser(eq("alice"), eq("/notifications/artifacts"), eq(n));
    }
}
