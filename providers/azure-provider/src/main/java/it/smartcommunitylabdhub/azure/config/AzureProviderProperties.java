/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.azure.config;

import java.time.Duration;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

@Getter
@Setter
@NoArgsConstructor
@ToString
@ConfigurationProperties(prefix = "credentials.provider.azure", ignoreUnknownFields = true)
public class AzureProviderProperties {

    private Boolean enable;

    //Entra tenant and Core service principal
    private String tenantId;
    private String clientId;

    @ToString.Exclude
    private String clientSecret;

    //target storage
    private String storageAccount;
    private String container;

    //SAS
    private Duration sasValidity;
    private String permissions;

    //claim carrying the Entra user object id
    private String claim;

    //object id lookup via Microsoft Graph, for users without the claim
    private Lookup lookup = new Lookup();

    public boolean isEnabled() {
        return (
            (enable != null && enable.booleanValue()) &&
            StringUtils.hasText(tenantId) &&
            StringUtils.hasText(clientId) &&
            StringUtils.hasText(clientSecret) &&
            StringUtils.hasText(storageAccount) &&
            StringUtils.hasText(container)
        );
    }

    public boolean isLookupEnabled() {
        return isEnabled() && lookup != null && lookup.getEnable() != null && lookup.getEnable().booleanValue();
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @ToString
    public static class Lookup {

        private Boolean enable;

        //user attribute matched against the core username (ex. userPrincipalName, mail)
        private String attribute;
    }
}
