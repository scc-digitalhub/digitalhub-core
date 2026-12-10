/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.user;

import it.smartcommunitylabdhub.authorization.repositories.UserRepository;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import jakarta.validation.constraints.NotNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Remove the user record (roles and attributes): right before tokens, which are always last
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 1)
@Slf4j
public class UserRecordFinalizer implements UserFinalizer {

    private UserRepository userRepository;

    @Autowired(required = false)
    public void setUserRepository(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public void finalize(@NotNull String user) {
        if (userRepository == null) {
            return;
        }

        try {
            userRepository.delete(user);
        } catch (RuntimeException e) {
            log.error("error removing record of user {}: {}", user, e.getMessage());
            throw new CoreRuntimeException("error removing user record: " + e.getMessage());
        }
    }
}
