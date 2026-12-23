/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.s3;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/**
 * The s3 sink, when audit is enabled and the admin chose it (audit.sink.type: s3)
 */
@Configuration
@ConditionalOnExpression("${audit.enabled:true} and '${audit.sink.type:file}' == '" + S3AuditConfig.SINK_S3 + "'")
@EnableConfigurationProperties(S3AuditProperties.class)
public class S3AuditConfig {

    public static final String SINK_S3 = "s3";

    @Bean
    public S3AuditSink s3AuditSink(S3AuditProperties properties) {
        Assert.isTrue(StringUtils.hasText(properties.getBucket()), "audit.sink.s3.bucket is required for the s3 audit sink");

        //static keys when given, otherwise the default chain: never the credentials of the files stores
        AwsCredentialsProvider credentials = StringUtils.hasText(properties.getAccessKey())
            ? StaticCredentialsProvider.create(
                AwsBasicCredentials.create(properties.getAccessKey(), properties.getSecretKey())
            )
            : DefaultCredentialsProvider.builder().build();

        S3ClientBuilder builder = S3Client.builder()
            .credentialsProvider(credentials)
            .region(Region.of(properties.getRegion()))
            .forcePathStyle(properties.isPathStyle())
            .overrideConfiguration(c ->
                c.apiCallTimeout(Duration.ofSeconds(30)).apiCallAttemptTimeout(Duration.ofSeconds(10))
            );
        if (StringUtils.hasText(properties.getEndpoint())) {
            builder.endpointOverride(URI.create(properties.getEndpoint()));
        }

        return new S3AuditSink(builder.build(), properties.getBucket(), properties.getPrefix());
    }
}
