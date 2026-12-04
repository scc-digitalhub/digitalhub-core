/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.runs.operations;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableAction;
import it.smartcommunitylabdhub.commons.infrastructure.RunnableOperation;
import it.smartcommunitylabdhub.commons.jackson.JacksonMapper;
import it.smartcommunitylabdhub.runtimes.operations.RunnableOperationEntry;
import it.smartcommunitylabdhub.runtimes.operations.RunnableOperationRegistry;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.Assert;

/**
 * Durable log of the pending runnable commands (JDBC, table runnable_operations).
 *
 * The payload is the runnable serialized as the runnable store does (CBOR), with its class. Pending ids are
 * also kept in memory for the observers' checks (single instance, as the lock manager).
 */
@Slf4j
public class JdbcRunnableOperationRegistry implements RunnableOperationRegistry {

    //portable DDL (H2, PostgreSQL): internal table, created if missing
    public static final String CREATE_TABLE_SQL =
        "CREATE TABLE IF NOT EXISTS runnable_operations (" +
        "id VARCHAR(255) NOT NULL, " +
        "operation_id VARCHAR(64) NOT NULL, " +
        "action VARCHAR(32) NOT NULL, " +
        "runnable_class VARCHAR(512) NOT NULL, " +
        "payload TEXT NOT NULL, " +
        "started_at TIMESTAMP NOT NULL, " +
        "last_attempt TIMESTAMP, " +
        "attempts INTEGER NOT NULL DEFAULT 0, " +
        "PRIMARY KEY (id)" +
        ")";

    private static final String DELETE_ID_SQL = "DELETE FROM runnable_operations WHERE id = ?";
    private static final String INSERT_SQL =
        "INSERT INTO runnable_operations (id, operation_id, action, runnable_class, payload, started_at, last_attempt, attempts) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String ATTEMPT_SQL =
        "UPDATE runnable_operations SET attempts = attempts + 1, last_attempt = ? WHERE id = ? AND operation_id = ?";
    private static final String SELECT_SQL = "SELECT * FROM runnable_operations WHERE id = ?";
    private static final String SELECT_ALL_SQL = "SELECT * FROM runnable_operations";
    private static final String DELETE_SQL = "DELETE FROM runnable_operations WHERE id = ? AND operation_id = ?";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper mapper = JacksonMapper.CBOR_OBJECT_MAPPER;

    //pending ids, for observers (no query on every refresh)
    private final Set<String> pending = ConcurrentHashMap.newKeySet();

    public JdbcRunnableOperationRegistry(@NotNull DataSource dataSource) {
        Assert.notNull(dataSource, "DataSource required");
        this.jdbcTemplate = new JdbcTemplate(dataSource);

        //internal and fundamental for orchestration: never depend on migrations being applied
        jdbcTemplate.execute(CREATE_TABLE_SQL);

        list().forEach(e -> pending.add(e.id()));
    }

    @Override
    public synchronized RunnableOperationEntry put(@NotNull RunnableOperation<?> operation) {
        Assert.notNull(operation, "operation can not be null");
        Assert.notNull(operation.getRunnable(), "runnable can not be null");
        Assert.hasText(operation.getId(), "operation id can not be null or empty");

        String id = operation.getId();
        String operationId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        String payload;
        try {
            payload = Base64.getEncoder().encodeToString(mapper.writeValueAsBytes(operation.getRunnable()));
        } catch (IOException e) {
            throw new IllegalArgumentException("unable to serialize runnable " + id + ": " + e.getMessage(), e);
        }

        //latest wins: replace any previous command
        jdbcTemplate.update(DELETE_ID_SQL, id);
        jdbcTemplate.update(
            INSERT_SQL,
            id,
            operationId,
            operation.getAction().name(),
            operation.getRunnable().getClass().getName(),
            payload,
            Timestamp.from(now),
            null,
            0
        );
        pending.add(id);

        return new RunnableOperationEntry(id, operationId, operation, now, null, 0);
    }

    @Override
    @Nullable
    public RunnableOperationEntry get(@NotNull String id) {
        try {
            return jdbcTemplate.queryForObject(SELECT_SQL, (rs, n) -> map(rs), id);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    @Override
    @Nullable
    public RunnableOperationEntry attempt(@NotNull String id, @NotNull String operationId) {
        int count = jdbcTemplate.update(ATTEMPT_SQL, Timestamp.from(Instant.now()), id, operationId);
        if (count == 0) {
            //replaced or closed meanwhile
            return null;
        }

        RunnableOperationEntry entry = get(id);
        return entry != null && operationId.equals(entry.operationId()) ? entry : null;
    }

    @Override
    public synchronized void remove(@NotNull String id, @NotNull String operationId) {
        jdbcTemplate.update(DELETE_SQL, id, operationId);
        if (get(id) == null) {
            pending.remove(id);
        }
    }

    @Override
    public List<RunnableOperationEntry> list() {
        return jdbcTemplate.query(SELECT_ALL_SQL, (rs, n) -> map(rs)).stream().filter(Objects::nonNull).toList();
    }

    @Override
    public boolean isPending(@NotNull String id) {
        return pending.contains(id);
    }

    @Nullable
    private RunnableOperationEntry map(ResultSet rs) throws SQLException {
        String id = rs.getString("id");
        try {
            Class<?> clazz = Class.forName(rs.getString("runnable_class"));
            if (!RunRunnable.class.isAssignableFrom(clazz)) {
                throw new IllegalArgumentException("not a runnable class: " + clazz.getName());
            }

            RunRunnable runnable = (RunRunnable) mapper.readValue(
                Base64.getDecoder().decode(rs.getString("payload")),
                clazz
            );
            RunnableOperation<?> operation = RunnableOperation.of(
                RunnableAction.valueOf(rs.getString("action")),
                runnable
            );

            Timestamp startedAt = rs.getTimestamp("started_at");
            Timestamp lastAttempt = rs.getTimestamp("last_attempt");
            return new RunnableOperationEntry(
                id,
                rs.getString("operation_id"),
                operation,
                startedAt != null ? startedAt.toInstant() : Instant.now(),
                lastAttempt != null ? lastAttempt.toInstant() : null,
                rs.getInt("attempts")
            );
        } catch (ClassNotFoundException | IOException | IllegalArgumentException e) {
            //unreadable entry: never block the others
            log.error("unable to read runnable operation {}: {}", id, e.getMessage());
            return null;
        }
    }
}
