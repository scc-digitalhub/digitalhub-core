/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.jdbc;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The jdbc sink, when audit is enabled and the admin chose it (audit.sink.type: jdbc)
 */
@Configuration
@ConditionalOnExpression("${audit.enabled:true} and '${audit.sink.type:file}' == '" + JdbcAuditConfig.SINK_JDBC + "'")
@EnableConfigurationProperties(JdbcAuditProperties.class)
public class JdbcAuditConfig {

    public static final String SINK_JDBC = "jdbc";

    @Bean
    public JdbcAuditSink jdbcAuditSink(JdbcAuditProperties properties) {
        return new JdbcAuditSink(
            properties.getUrl(),
            properties.getUsername(),
            properties.getPassword(),
            properties.getTable()
        );
    }
}
