/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import it.smartcommunitylabdhub.audit.AuditEntry;
import it.smartcommunitylabdhub.audit.AuditSink;
import it.smartcommunitylabdhub.audit.format.AuditRecordSerializer;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * One row per record in a table created by the admin, on a datasource of its own (never core's database, never a
 * bean). Columns follow the compact format of CloudEvents: the context attributes, the extensions as one JSON object,
 * the data as the canonical text (never json/jsonb: it must stay as hashed), plus copies of chainid, project and
 * actor for indexes. specversion and datacontenttype are fixed, not stored. One auto-committed insert per record,
 * no buffer: a record is stored or reported as failed.
 */
@Slf4j
public class JdbcAuditSink implements AuditSink {

    private static final Pattern TABLE = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)?");
    //context attributes stored as columns, or fixed: everything else is an extension
    private static final Set<String> CONTEXT = Set.of(
        "specversion",
        "id",
        "source",
        "type",
        "subject",
        "time",
        "datacontenttype",
        "dataschema"
    );
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final int POOL_SIZE = 2;
    private static final long CONNECTION_TIMEOUT_MS = 5000;
    private static final int STATEMENT_TIMEOUT_S = 10;

    private final HikariDataSource dataSource;
    private final String table;
    private final String insert;

    //extensions are sent untyped to postgres, so that a jsonb column accepts them
    private volatile boolean postgres;

    public JdbcAuditSink(String url, String username, String password, String table) {
        Assert.isTrue(StringUtils.hasText(url), "audit.sink.jdbc.url is required for the jdbc audit sink");
        Assert.isTrue(
            StringUtils.hasText(table) && TABLE.matcher(table).matches(),
            "audit.sink.jdbc.table must be a table name, optionally with its schema"
        );

        HikariConfig config = new HikariConfig();
        config.setPoolName("audit-jdbc");
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(POOL_SIZE);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(CONNECTION_TIMEOUT_MS);
        config.setAutoCommit(true);
        //connect in check(), not when built
        config.setInitializationFailTimeout(-1);
        this.dataSource = new HikariDataSource(config);
        this.table = table;

        this.insert =
            "INSERT INTO " +
            table +
            " (id, source, type, subject, time, extensions, data, chainid, project, actor)" +
            " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    }

    /**
     * Connects and inserts a probe row in a transaction rolled back: needs only the insert permission
     */
    @Override
    public void check() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            postgres = "PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());

            Map<String, String> attrs = new LinkedHashMap<>();
            attrs.put(AuditRecordSerializer.ACTOR, "check");
            attrs.put(AuditRecordSerializer.CHAINID, "check");

            connection.setAutoCommit(false);
            try {
                insert(
                    connection,
                    UUID.randomUUID().toString(),
                    "check",
                    "audit.check",
                    null,
                    Instant.now(),
                    attrs,
                    "{}"
                );
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }

        //never the url: it may carry credentials
        log.info("audit jdbc sink ready: table {}", table);
    }

    @Override
    public void write(AuditEntry entry) throws Exception {
        Map<String, String> attrs = entry.attributes();
        try (Connection connection = dataSource.getConnection()) {
            insert(
                connection,
                attrs.get("id"),
                attrs.get("source"),
                attrs.get("type"),
                attrs.get("subject"),
                //the time attribute, as written
                entry.record().timestamp().truncatedTo(ChronoUnit.MILLIS),
                attrs,
                new String(entry.data(), StandardCharsets.UTF_8)
            );
        }
    }

    /**
     * Nothing buffered: closes the datasource at shutdown
     */
    @Override
    public void flush() throws Exception {
        dataSource.close();
    }

    private void insert(
        Connection connection,
        String id,
        String source,
        String type,
        String subject,
        Instant time,
        Map<String, String> attrs,
        String data
    ) throws SQLException, JsonProcessingException {
        Map<String, String> extensions = new LinkedHashMap<>();
        attrs.forEach((k, v) -> {
            if (!CONTEXT.contains(k) && v != null) {
                extensions.put(k, v);
            }
        });
        String json = JSON.writeValueAsString(extensions);

        try (PreparedStatement statement = connection.prepareStatement(insert)) {
            statement.setQueryTimeout(STATEMENT_TIMEOUT_S);
            statement.setString(1, id);
            statement.setString(2, source);
            statement.setString(3, type);
            statement.setString(4, subject);
            statement.setObject(5, OffsetDateTime.ofInstant(time, ZoneOffset.UTC));
            if (postgres) {
                statement.setObject(6, json, Types.OTHER);
            } else {
                statement.setString(6, json);
            }
            statement.setString(7, data);
            statement.setString(8, extensions.get(AuditRecordSerializer.CHAINID));
            statement.setString(9, extensions.get(AuditRecordSerializer.PROJECT));
            statement.setString(10, extensions.get(AuditRecordSerializer.ACTOR));
            statement.executeUpdate();
        }
    }
}
