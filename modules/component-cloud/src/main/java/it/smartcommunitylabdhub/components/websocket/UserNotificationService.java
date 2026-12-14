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

package it.smartcommunitylabdhub.components.websocket;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.utils.EntityUtils;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
@Slf4j
public class UserNotificationService {

    public static final String PREFIX = "/notifications";
    public static final String USER_PREFIX = "/user/";

    /**
     * Pattern of the project-scoped destinations, with the project as variable
     */
    public static final String PROJECT_VARIABLE = "project";
    public static final String PROJECT_PATTERN = PREFIX + "/{" + PROJECT_VARIABLE + "}/**";

    private final SimpMessagingTemplate messagingTemplate;

    public UserNotificationService(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    public void broadcast(@NotNull UserNotification<? extends BaseDTO> notification) {
        if (notification.getUser() != null) {
            log.warn("notification has a user");
            return;
        }

        if (notification.getDto() == null) {
            log.warn("notification has no dto");
            return;
        }

        //broadcasts are scoped to the project: subscriptions are authorized per project
        String project = notification.getDto().getProject();
        if (!StringUtils.hasText(project)) {
            log.warn("notification has no project");
            return;
        }

        Class<? extends BaseDTO> clazz = notification.getDto().getClass();
        String entityName = EntityUtils.getEntityName(clazz);

        log.debug("notify {} {} change", entityName, notification.getId());
        if (log.isTraceEnabled()) {
            log.trace("dto: {}", notification.getDto());
        }

        //send whole event as payload
        broadcast(projectDestination(project, entityName, notification.getDto().getId()), notification);
        broadcast(projectDestination(project, entityName), notification);
    }

    public void broadcast(String destination, Serializable payload) {
        log.debug("broadcast to {}", destination);

        if (log.isTraceEnabled()) {
            log.trace("payload: {}", payload);
        }

        try {
            //send to user via webSocket
            messagingTemplate.convertAndSend(destination, payload);
        } catch (MessagingException e) {
            log.error("Error sending message", e);
        }
    }

    public void notifyUser(@NotNull UserNotification<? extends BaseDTO> notification) {
        if (notification.getUser() == null) {
            log.warn("notification has no user");
            return;
        }

        Class<? extends BaseDTO> clazz = notification.getDto().getClass();
        String entityName = EntityUtils.getEntityName(clazz);

        log.debug("notify {} {} change to user {}", entityName, notification.getId(), notification.getUser());
        if (log.isTraceEnabled()) {
            log.trace("dto: {}", notification.getDto());
        }

        //send whole event as payload
        notify(notification.getUser(), buildDestination(entityName), notification);
    }

    public void notifyOwner(@NotNull BaseDTO dto) {
        if (dto.getUser() == null) {
            log.warn("dto has no user");
            if (log.isTraceEnabled()) {
                log.trace("dto: {}", dto);
            }

            return;
        }

        log.debug("notify dto {} change", dto.getId());
        if (log.isTraceEnabled()) {
            log.trace("dto: {}", dto);
        }

        //send dto as payload
        notify(dto.getUser(), buildDestination(dto.getClass()), dto);
    }

    public void notify(String user, String destination, Serializable payload) {
        log.debug("notify {} to {}", user, destination);

        if (log.isTraceEnabled()) {
            log.trace("payload: {}", payload);
        }

        try {
            //send to user via webSocket
            messagingTemplate.convertAndSendToUser(user, destination, payload);
        } catch (MessagingException e) {
            log.error("Error sending message", e);
        }
    }

    /**
     * Destination of the changes to the entities of a kind in a project:
     * /notifications/{project}/{entity}s. The first segment is always the project,
     * also for the project itself (/notifications/{project}/projects/{project}).
     */
    public static String projectDestination(String project, String name) {
        //use simple name  (pluralized) as dest
        return PREFIX + "/" + project + "/" + name.toLowerCase() + "s";
    }

    /**
     * Destination of the changes to one entity: /notifications/{project}/{entity}s/{id}.
     */
    public static String projectDestination(String project, String name, String id) {
        return projectDestination(project, name) + "/" + id;
    }

    private String buildDestination(String name) {
        //user destinations: /user/notifications/{entity}s, resolved per user by the broker
        return PREFIX + "/" + name.toLowerCase() + "s";
    }

    private String buildDestination(Class<? extends BaseDTO> clazz) {
        return buildDestination(EntityUtils.getEntityName(clazz));
    }
}
