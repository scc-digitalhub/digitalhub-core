/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.s3;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Own client and credentials of the s3 sink: never the files stores or the credentials of users
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "audit.sink.s3")
public class S3AuditProperties {

    private String bucket;
    private String prefix = "audit/";
    //empty: AWS
    private String endpoint;
    private String region = "us-east-1";
    private boolean pathStyle = false;
    //empty: the default chain of the SDK (workload identity, instance roles, environment)
    private String accessKey;
    private String secretKey;
}
