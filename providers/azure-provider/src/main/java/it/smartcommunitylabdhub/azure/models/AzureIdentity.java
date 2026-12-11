/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.azure.models;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import it.smartcommunitylabdhub.authorization.model.AbstractCredentials;
import java.util.Collections;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.springframework.util.StringUtils;

/**
 * Entra object id of the user, extracted from the authentication token.
 * Written back as a claim in core tokens, so that it survives across requests.
 */
@Getter
@Setter
@ToString
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AzureIdentity extends AbstractCredentials {

    public static final String DEFAULT_CLAIM = "oid";

    @JsonIgnore
    private String claim;

    @JsonIgnore
    private String objectId;

    @Override
    public Map<String, String> toMap() {
        //write object id under requested claim
        String k = StringUtils.hasText(claim) ? claim : DEFAULT_CLAIM;
        return Collections.singletonMap(k, objectId);
    }
}
