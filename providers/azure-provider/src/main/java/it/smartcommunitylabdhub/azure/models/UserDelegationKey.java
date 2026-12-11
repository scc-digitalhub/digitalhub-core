/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.azure.models;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.ToString;

/**
 * User delegation key as returned by the blob service.
 * Signed fields are kept verbatim: they go unchanged in the SAS and its signature.
 */
@Getter
@ToString
@Builder
@AllArgsConstructor
public class UserDelegationKey {

    private final String signedOid;
    private final String signedTid;
    private final String signedStart;
    private final String signedExpiry;
    private final String signedService;
    private final String signedVersion;

    @ToString.Exclude
    private final String value;

    public Instant getExpiry() {
        return Instant.parse(signedExpiry);
    }
}
