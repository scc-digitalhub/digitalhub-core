/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.authorization.model;

import java.io.Serializable;
import java.util.Date;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/**
 * The core record of a user: the explicitly assigned roles (written only by admins or startup configuration) and the
 * attributes, a generic map nested by namespace (ex. "oidc" for the upstream claims copied at login, one namespace per
 * credentials provider). Values are plain JSON types.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString
public class User implements Serializable {

    /**
     * Opaque id, random, assigned at creation: the identity of the user where the username must not appear (audit)
     */
    private String id;

    private String username;

    private String[] roles;

    private Map<String, Map<String, Object>> attributes;

    private Date created;

    private Date updated;
}
