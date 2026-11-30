/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.user;

import it.smartcommunitylabdhub.authorization.model.ResourceShareEntity;
import it.smartcommunitylabdhub.authorization.services.ResourceSharingService;
import it.smartcommunitylabdhub.commons.exceptions.CoreRuntimeException;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Revoke the shares made to the user and the ones made by the user
 */
@Component
@Order(300)
@Slf4j
public class UserSharesFinalizer implements UserFinalizer {

    @Autowired
    private ResourceSharingService sharingService;

    @Override
    @CacheEvict(value = { "findIdsBySharedTo", "findNamesBySharedTo" }, allEntries = true)
    public void finalize(@NotNull String user) {
        List<ResourceShareEntity> shares = new ArrayList<>();
        try {
            shares.addAll(sharingService.listByUser(user));
            shares.addAll(sharingService.listByOwner(user));
        } catch (StoreException e) {
            throw new CoreRuntimeException("error listing shares of user " + user + ": " + e.getMessage(), e);
        }

        List<String> failed = new ArrayList<>();
        for (ResourceShareEntity share : shares) {
            try {
                log.debug("revoke share {} of user {}", share.getId(), user);
                sharingService.revoke(share.getId());
            } catch (StoreException | RuntimeException e) {
                log.error("error revoking share {} of user {}: {}", share.getId(), user, e.getMessage());
                failed.add(share.getId());
            }
        }

        if (!failed.isEmpty()) {
            throw new CoreRuntimeException("error revoking shares " + failed);
        }
    }
}
