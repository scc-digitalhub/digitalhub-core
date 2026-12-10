/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.metrics.persistence;

import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.models.metrics.MetricPoint;
import it.smartcommunitylabdhub.metrics.MetricsQuery;
import it.smartcommunitylabdhub.metrics.MetricsStore;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.keygen.StringKeyGenerator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * Portable (H2, PostgreSQL) JDBC metrics store, on the tables {@code metric_series} and {@code metric_points}
 * created by the migrations. Writes run in a transaction when a transaction manager is available.
 */
@Component
@Slf4j
public class JdbcMetricsStore implements MetricsStore {

    private static final String SELECT_SERIES_SQL =
        "SELECT id FROM metric_series WHERE entity_name = ? AND entity_id = ? AND name = ?";
    private static final String SELECT_ENTITY_SERIES_SQL =
        "SELECT id FROM metric_series WHERE entity_name = ? AND entity_id = ?";
    private static final String INSERT_SERIES_SQL =
        "INSERT INTO metric_series (id, project, entity_name, entity_id, name, created, updated) VALUES (?, ?, ?, ?, ?, ?, ?)";
    private static final String TOUCH_SERIES_SQL = "UPDATE metric_series SET updated = ? WHERE id = ?";
    private static final String DELETE_SERIES_SQL = "DELETE FROM metric_series WHERE id = ?";

    private static final String INSERT_POINT_SQL =
        "INSERT INTO metric_points (series_id, ts, step, val) VALUES (?, ?, ?, ?)";
    private static final String DELETE_POINTS_SQL = "DELETE FROM metric_points WHERE series_id = ?";
    private static final String COUNT_POINTS_SQL =
        "SELECT COUNT(*) FROM metric_points p JOIN metric_series s ON s.id = p.series_id " +
        "WHERE s.entity_name = ? AND s.entity_id = ? AND s.name = ?";

    private static final int BATCH_SIZE = 1000;

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    private StringKeyGenerator keyGenerator = () -> UUID.randomUUID().toString().replace("-", "");

    @Autowired
    public JdbcMetricsStore(DataSource dataSource, ObjectProvider<PlatformTransactionManager> transactionManager) {
        this(dataSource, transactionManager.getIfUnique());
    }

    public JdbcMetricsStore(@NotNull DataSource dataSource, @Nullable PlatformTransactionManager transactionManager) {
        Assert.notNull(dataSource, "DataSource required");
        this.jdbcTemplate = new JdbcTemplate(dataSource);

        //single writes are transactional when possible, never joining an outer transaction
        if (transactionManager != null) {
            this.transactionTemplate = new TransactionTemplate(transactionManager);
            this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        } else {
            this.transactionTemplate = null;
        }
    }

    @Autowired(required = false)
    public void setKeyGenerator(StringKeyGenerator keyGenerator) {
        Assert.notNull(keyGenerator, "key generator can not be null");
        this.keyGenerator = keyGenerator;
    }

    /*
     * Read
     */

    @Override
    public Map<String, List<MetricPoint>> find(
        @NotNull String entityName,
        @NotNull String entityId,
        @Nullable MetricsQuery query
    ) throws StoreException {
        log.debug("find metrics for {} {}", entityName, entityId);
        try {
            return select(entityName, entityId, null, query);
        } catch (DataAccessException e) {
            throw new StoreException("error reading metrics: " + e.getMessage(), e);
        }
    }

    @Override
    public @Nullable List<MetricPoint> find(
        @NotNull String entityName,
        @NotNull String entityId,
        @NotNull String name,
        @Nullable MetricsQuery query
    ) throws StoreException {
        log.debug("find metric {} for {} {}", name, entityName, entityId);
        try {
            return select(entityName, entityId, name, query).get(name);
        } catch (DataAccessException e) {
            throw new StoreException("error reading metrics: " + e.getMessage(), e);
        }
    }

    @Override
    public long count(@NotNull String entityName, @NotNull String entityId, @NotNull String name)
        throws StoreException {
        try {
            Long count = jdbcTemplate.queryForObject(COUNT_POINTS_SQL, Long.class, entityName, entityId, name);
            return count != null ? count : 0;
        } catch (DataAccessException e) {
            throw new StoreException("error reading metrics: " + e.getMessage(), e);
        }
    }

    private Map<String, List<MetricPoint>> select(
        String entityName,
        String entityId,
        @Nullable String exactName,
        @Nullable MetricsQuery query
    ) {
        Integer limit = query != null ? query.getLimit() : null;
        if (limit != null && limit < 0) {
            throw new IllegalArgumentException("invalid limit");
        }

        //points of the matching series, filtered and numbered per series when limited
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT s.name AS name, p.ts AS ts, p.step AS step, p.val AS val FROM metric_series s ");
        sql.append("LEFT JOIN (SELECT q.series_id, q.ts, q.step, q.val");
        if (limit != null) {
            sql.append(", ROW_NUMBER() OVER (PARTITION BY q.series_id ORDER BY q.ts, q.step NULLS LAST) AS rn");
        }
        sql.append(" FROM metric_points q JOIN metric_series qs ON qs.id = q.series_id WHERE ");
        appendSeriesFilter("qs", entityName, entityId, exactName, query, sql, args);
        appendPointsFilter("q", query, sql, args);
        sql.append(") p ON p.series_id = s.id");
        if (limit != null) {
            sql.append(" AND p.rn <= ?");
            args.add(limit);
        }
        sql.append(" WHERE ");
        appendSeriesFilter("s", entityName, entityId, exactName, query, sql, args);
        sql.append(" ORDER BY s.name, p.ts, p.step NULLS LAST");

        Map<String, List<MetricPoint>> result = new LinkedHashMap<>();
        jdbcTemplate.query(
            sql.toString(),
            rs -> {
                List<MetricPoint> points = result.computeIfAbsent(rs.getString("name"), k -> new ArrayList<>());
                MetricPoint point = mapPoint(rs);
                if (point != null) {
                    points.add(point);
                }
            },
            args.toArray()
        );

        return result;
    }

    private void appendSeriesFilter(
        String alias,
        String entityName,
        String entityId,
        @Nullable String exactName,
        @Nullable MetricsQuery query,
        StringBuilder sql,
        List<Object> args
    ) {
        sql.append(alias).append(".entity_name = ? AND ").append(alias).append(".entity_id = ?");
        args.add(entityName);
        args.add(entityId);

        if (exactName != null) {
            sql.append(" AND ").append(alias).append(".name = ?");
            args.add(exactName);
        }

        List<String> names = query != null && query.getNames() != null
            ? query.getNames().stream().filter(StringUtils::hasText).toList()
            : List.of();
        if (names.isEmpty() || names.contains(MetricsQuery.PREFIX_WILDCARD)) {
            return;
        }

        List<String> clauses = new ArrayList<>();
        for (String name : names) {
            if (name.endsWith(MetricsQuery.PREFIX_WILDCARD)) {
                String prefix = name.substring(0, name.length() - MetricsQuery.PREFIX_WILDCARD.length());
                clauses.add(alias + ".name LIKE ? ESCAPE '\\'");
                args.add(escapeLike(prefix) + "%");
            } else {
                clauses.add(alias + ".name = ?");
                args.add(name);
            }
        }
        sql.append(" AND (").append(String.join(" OR ", clauses)).append(")");
    }

    private void appendPointsFilter(String alias, @Nullable MetricsQuery query, StringBuilder sql, List<Object> args) {
        if (query == null) {
            return;
        }
        if (query.getFrom() != null) {
            sql.append(" AND ").append(alias).append(".ts >= ?");
            args.add(toTimestamp(query.getFrom()));
        }
        if (query.getTo() != null) {
            sql.append(" AND ").append(alias).append(".ts <= ?");
            args.add(toTimestamp(query.getTo()));
        }
        if (query.getStepFrom() != null) {
            sql.append(" AND ").append(alias).append(".step >= ?");
            args.add(query.getStepFrom());
        }
        if (query.getStepTo() != null) {
            sql.append(" AND ").append(alias).append(".step <= ?");
            args.add(query.getStepTo());
        }
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static @Nullable MetricPoint mapPoint(ResultSet rs) throws SQLException {
        OffsetDateTime ts = rs.getObject("ts", OffsetDateTime.class);
        if (ts == null) {
            //series without (matching) points
            return null;
        }

        long step = rs.getLong("step");
        Long s = rs.wasNull() ? null : step;
        return new MetricPoint(ts.toInstant().toEpochMilli(), s, rs.getDouble("val"));
    }

    /*
     * Write
     */

    @Override
    public void append(
        @NotNull String project,
        @NotNull String entityName,
        @NotNull String entityId,
        @NotNull String name,
        @NotNull List<MetricPoint> points
    ) throws StoreException {
        log.debug("append {} points to metric {} for {} {}", points.size(), name, entityName, entityId);
        write(() -> {
            String id = ensureSeries(project, entityName, entityId, name);
            insertPoints(id, points);
            touch(id);
        });
    }

    @Override
    public void replace(
        @NotNull String project,
        @NotNull String entityName,
        @NotNull String entityId,
        @NotNull String name,
        @NotNull List<MetricPoint> points
    ) throws StoreException {
        log.debug("replace metric {} for {} {} with {} points", name, entityName, entityId, points.size());
        write(() -> {
            String id = ensureSeries(project, entityName, entityId, name);
            jdbcTemplate.update(DELETE_POINTS_SQL, id);
            insertPoints(id, points);
            touch(id);
        });
    }

    @Override
    public void delete(@NotNull String entityName, @NotNull String entityId, @NotNull String name)
        throws StoreException {
        log.debug("delete metric {} for {} {}", name, entityName, entityId);
        write(() ->
            jdbcTemplate
                .queryForList(SELECT_SERIES_SQL, String.class, entityName, entityId, name)
                .forEach(this::deleteSeries)
        );
    }

    @Override
    public void delete(@NotNull String entityName, @NotNull String entityId) throws StoreException {
        log.debug("delete metrics for {} {}", entityName, entityId);
        write(() ->
            jdbcTemplate
                .queryForList(SELECT_ENTITY_SERIES_SQL, String.class, entityName, entityId)
                .forEach(this::deleteSeries)
        );
    }

    private void deleteSeries(String id) {
        jdbcTemplate.update(DELETE_POINTS_SQL, id);
        jdbcTemplate.update(DELETE_SERIES_SQL, id);
    }

    private String ensureSeries(String project, String entityName, String entityId, String name) {
        List<String> ids = jdbcTemplate.queryForList(SELECT_SERIES_SQL, String.class, entityName, entityId, name);
        if (!ids.isEmpty()) {
            return ids.get(0);
        }

        String id = keyGenerator.generateKey();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        try {
            jdbcTemplate.update(INSERT_SERIES_SQL, id, project, entityName, entityId, name, now, now);
            return id;
        } catch (DuplicateKeyException e) {
            //created concurrently: use the existing one
            return jdbcTemplate.queryForObject(SELECT_SERIES_SQL, String.class, entityName, entityId, name);
        }
    }

    private void insertPoints(String id, List<MetricPoint> points) {
        if (points.isEmpty()) {
            return;
        }

        jdbcTemplate.batchUpdate(
            INSERT_POINT_SQL,
            points,
            BATCH_SIZE,
            (ps, p) -> {
                if (p.getTime() == null || p.getValue() == null) {
                    throw new IllegalArgumentException("invalid metric point: missing time or value");
                }
                ps.setString(1, id);
                ps.setObject(2, toTimestamp(p.getTime()));
                if (p.getStep() != null) {
                    ps.setLong(3, p.getStep());
                } else {
                    ps.setNull(3, Types.BIGINT);
                }
                ps.setDouble(4, p.getValue());
            }
        );
    }

    private void touch(String id) {
        jdbcTemplate.update(TOUCH_SERIES_SQL, OffsetDateTime.now(ZoneOffset.UTC), id);
    }

    private void write(Runnable work) throws StoreException {
        try {
            if (transactionTemplate != null) {
                transactionTemplate.executeWithoutResult(status -> work.run());
            } else {
                work.run();
            }
        } catch (DataAccessException e) {
            throw new StoreException("error writing metrics: " + e.getMessage(), e);
        }
    }

    private static OffsetDateTime toTimestamp(long epochMillis) {
        return OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC);
    }
}
