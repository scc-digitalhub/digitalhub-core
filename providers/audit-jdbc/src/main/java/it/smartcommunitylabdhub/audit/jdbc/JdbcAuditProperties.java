/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.jdbc;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Own datasource of the jdbc sink: never core's database
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "audit.sink.jdbc")
public class JdbcAuditProperties {

    public static final String DEFAULT_TABLE = "audit_records";

    private String url;
    private String username;
    private String password;
    private String table = DEFAULT_TABLE;
}
