/*
 * SPDX-FileCopyrightText: © 2026 DSLab - Fondazione Bruno Kessler
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.azure.config;

import it.smartcommunitylabdhub.azure.AzureCredentialsProvider;
import it.smartcommunitylabdhub.azure.client.AzureStorageClient;
import it.smartcommunitylabdhub.commons.config.YamlPropertySourceFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

@Configuration
@PropertySource(value = "classpath:/credentials-provider-azure.yml", factory = YamlPropertySourceFactory.class)
@EnableConfigurationProperties({ AzureProviderProperties.class })
public class AzureProviderConfig {

    @Bean
    @ConditionalOnProperty(name = "credentials.provider.azure.enable", havingValue = "true", matchIfMissing = false)
    AzureCredentialsProvider azureCredentialsProvider(AzureProviderProperties azureProviderProperties) {
        return new AzureCredentialsProvider(
            azureProviderProperties,
            new AzureStorageClient(azureProviderProperties)
        );
    }
}
