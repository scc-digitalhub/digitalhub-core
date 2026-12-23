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
package it.smartcommunitylabdhub.authorization.owner;

import jakarta.annotation.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextImpl;

/**
 * Security context for operations performed ON BEHALF of the owner of an object.
 *
 * The authentication is the OWNER's one: every execution (credentials, runtimes, dispatched work)
 * uses it. The actor is the REAL user who requested the operation, kept only for auditing: its name (as in
 * updatedBy) and, when known, its authentication (the audit trail reads the user id and the flow from it).
 */
public class DelegatedSecurityContext extends SecurityContextImpl {

    private final String actor;
    private final Authentication actorAuthentication;

    public DelegatedSecurityContext(Authentication owner, @Nullable String actor) {
        this(owner, actor, null);
    }

    public DelegatedSecurityContext(
        Authentication owner,
        @Nullable String actor,
        @Nullable Authentication actorAuthentication
    ) {
        super(owner);
        this.actor = actor;
        this.actorAuthentication = actorAuthentication;
    }

    /**
     * The real user who requested the operation, if known
     */
    public @Nullable String getActor() {
        return actor;
    }

    /**
     * The authentication of the real user who requested the operation, if known
     */
    public @Nullable Authentication getActorAuthentication() {
        return actorAuthentication;
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof DelegatedSecurityContext other)) {
            return false;
        }
        return (
            super.equals(obj) &&
            java.util.Objects.equals(actor, other.actor) &&
            java.util.Objects.equals(actorAuthentication, other.actorAuthentication)
        );
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(super.hashCode(), actor, actorAuthentication);
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + " [Authentication=" + getAuthentication() + ", Actor=" + actor + "]";
    }
}
