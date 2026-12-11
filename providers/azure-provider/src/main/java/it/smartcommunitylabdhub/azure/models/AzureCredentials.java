/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.azure.models;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import it.smartcommunitylabdhub.authorization.model.AbstractCredentials;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/**
 * User delegation SAS for the configured container, bound to the user object id (suoid).
 * Keys are exposed uppercase as env variables in run pods.
 */
@Getter
@Setter
@ToString
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AzureCredentials extends AbstractCredentials {

    @JsonProperty("azure_storage_account_name")
    private String accountName;

    //the sas is scoped to this container (filesystem)
    @JsonProperty("azure_storage_container_name")
    private String containerName;

    @JsonProperty("azure_storage_sas_token")
    @ToString.Exclude
    private String sasToken;

    //ISO-8601 instant
    @JsonProperty("azure_storage_sas_expires_on")
    private String expiresOn;

    @Override
    public void eraseCredentials() {
        this.sasToken = null;
    }
}
