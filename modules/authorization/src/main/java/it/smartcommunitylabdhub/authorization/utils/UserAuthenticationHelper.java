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

package it.smartcommunitylabdhub.authorization.utils;

import it.smartcommunitylabdhub.authorization.model.User;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.commons.audit.AuditEvent;
import it.smartcommunitylabdhub.commons.audit.AuditTarget;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Read the core identity of the current context. Read only: the identity is built only by the identity builder
 * ({@code UserAuthenticationManager}), never here.
 */
@Slf4j
public class UserAuthenticationHelper {

    //audit of users: interactive logins, the record created at the first login, the user deleted
    public static final String AUDIT_USER_LOGIN = "user.login";
    public static final String AUDIT_USER_CREATE = "user.create";
    public static final String AUDIT_USER_DELETE = "user.delete";

    /**
     * @return the core identity of the current context, null when there is none (ex. anonymous)
     */
    public static UserAuthentication getUserAuthentication() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth instanceof UserAuthentication user ? user : null;
    }

    /**
     * Publish an audit event about a user (target: the user record, by opaque id) under the identity of that user: the
     * current context when it already is that user (a delegating actor is kept), otherwise the user alone for the
     * time of the publish. The producer hands its publisher over ({@code auditPublisher::publish}), so that the
     * publish runs in a frame of the producer: the source of the record is the producer, never this helper. Never
     * throws.
     */
    public static void publish(
        @Nullable UserAuthentication user,
        String type,
        String result,
        LinkedHashMap<String, Serializable> payload,
        @Nullable Consumer<AuditEvent<?, ?>> publisher
    ) {
        if (publisher == null || user == null) {
            return;
        }

        AuditEvent<LinkedHashMap<String, Serializable>, User> event = event(user.getId(), type, result, payload);
        if (event != null) {
            asUser(user, () -> publisher.accept(event));
        }
    }

    /**
     * An audit event about a user: the target is the user record, by opaque id. Null, logged, when it can not be
     * built.
     */
    @Nullable
    public static AuditEvent<LinkedHashMap<String, Serializable>, User> event(
        @Nullable String userId,
        String type,
        String result,
        LinkedHashMap<String, Serializable> payload
    ) {
        try {
            return new AuditEvent<>(type, new AuditTarget<>(User.class, userId), result, payload);
        } catch (IllegalArgumentException e) {
            log.error("audit event {} not recorded: {}", type, e.getMessage());
            return null;
        }
    }

    /**
     * Run the action under the identity of the user: the current context when it already is that user (a delegating
     * actor is kept), otherwise the user alone for the time of the action
     */
    public static void asUser(@NotNull UserAuthentication user, @NotNull Runnable action) {
        UserAuthentication current = getUserAuthentication();
        if (current != null && user.getId() != null && user.getId().equals(current.getId())) {
            action.run();
            return;
        }

        SecurityContext previous = SecurityContextHolder.getContext();
        try {
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(user);
            SecurityContextHolder.setContext(context);
            action.run();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private UserAuthenticationHelper() {}
}
