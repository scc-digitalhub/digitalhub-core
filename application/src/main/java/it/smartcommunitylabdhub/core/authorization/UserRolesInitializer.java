/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.authorization;

import it.smartcommunitylabdhub.authorization.model.User;
import it.smartcommunitylabdhub.authorization.repositories.UserRepository;
import it.smartcommunitylabdhub.commons.config.SecurityProperties;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Startup configuration of roles: the configured basic user and the client get their roles assigned in the user
 * record, as an admin would. Existing roles are kept, missing ones are added.
 */
@Component
@Slf4j
public class UserRolesInitializer {

    private final UserRepository userRepository;
    private final SecurityProperties securityProperties;

    @Value("${jwt.client-id}")
    private String clientId;

    @Autowired
    public UserRolesInitializer(UserRepository userRepository, SecurityProperties securityProperties) {
        this.userRepository = userRepository;
        this.securityProperties = securityProperties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void init() {
        if (!securityProperties.isRequired()) {
            return;
        }

        if (securityProperties.isBasicAuthEnabled()) {
            ensure(
                securityProperties.getBasic().getUsername(),
                UserAuthenticationManagerImpl.ROLE_ADMIN,
                UserAuthenticationManagerImpl.ROLE_USER
            );
        }

        if (StringUtils.hasText(clientId)) {
            ensure(clientId, UserAuthenticationManagerImpl.ROLE_ADMIN);
        }
    }

    private void ensure(String username, String... roles) {
        try {
            User user = userRepository.find(username);
            Set<String> current = new LinkedHashSet<>();
            if (user != null && user.getRoles() != null) {
                current.addAll(Arrays.asList(user.getRoles()));
            }

            if (!current.containsAll(Arrays.asList(roles))) {
                current.addAll(Arrays.asList(roles));
                log.info("assign roles {} to user {}", current, username);
                userRepository.setRoles(username, current.toArray(String[]::new));
            }
        } catch (RuntimeException e) {
            log.error("error assigning roles to user {}: {}", username, e.getMessage());
        }
    }
}
