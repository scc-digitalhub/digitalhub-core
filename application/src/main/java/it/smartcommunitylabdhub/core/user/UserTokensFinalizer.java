/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.user;

import it.smartcommunitylabdhub.authorization.model.PersonalAccessToken;
import it.smartcommunitylabdhub.authorization.model.RefreshToken;
import it.smartcommunitylabdhub.authorization.services.JwtTokenService;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Revoke every token of the user: always last
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@Slf4j
public class UserTokensFinalizer implements UserFinalizer {

    private JwtTokenService jwtTokenService;

    @Autowired(required = false)
    public void setJwtTokenService(JwtTokenService jwtTokenService) {
        this.jwtTokenService = jwtTokenService;
    }

    @Override
    public void finalize(@NotNull String user) {
        if (jwtTokenService == null) {
            return;
        }

        List<String> failed = new ArrayList<>();
        for (RefreshToken token : jwtTokenService.findRefreshTokens(user)) {
            try {
                jwtTokenService.deleteRefreshToken(user, token.getId());
            } catch (RuntimeException e) {
                log.error("error revoking refresh token {} of user {}: {}", token.getId(), user, e.getMessage());
                failed.add(token.getId());
            }
        }

        for (PersonalAccessToken token : jwtTokenService.findPersonalAccessTokens(user)) {
            try {
                jwtTokenService.deletePersonalAccessToken(user, token.getId());
            } catch (RuntimeException e) {
                log.error("error revoking personal token {} of user {}: {}", token.getId(), user, e.getMessage());
                failed.add(token.getId());
            }
        }

        if (!failed.isEmpty()) {
            throw new CoreRuntimeException("error revoking tokens " + failed);
        }
    }
}
